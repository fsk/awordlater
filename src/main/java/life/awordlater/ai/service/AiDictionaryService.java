package life.awordlater.ai.service;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import life.awordlater.ai.configuration.AiProperties;
import life.awordlater.ai.dto.request.DictionaryCompleteRequest;
import life.awordlater.ai.dto.response.DictionaryCompleteResponse;
import life.awordlater.ai.mapper.AiDictionaryMapper;
import life.awordlater.ai.model.ApprovedDictionaryContent;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.policy.AiContentValidationPolicy;
import life.awordlater.ai.provider.AiDictionaryGenerator;
import life.awordlater.ai.provider.AiDictionaryValidator;
import life.awordlater.ai.provider.DictionaryGenerationRequest;
import life.awordlater.ai.provider.DictionaryGenerationResult;
import life.awordlater.ai.provider.DictionaryValidationRequest;
import life.awordlater.ai.provider.DictionaryValidationResult;
import life.awordlater.ai.provider.GenerationOutcome;
import life.awordlater.ai.provider.ValidationDecision;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.Feature;
import life.awordlater.subscription.model.MembershipEvaluation;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.word.model.LanguageTagPolicy;
import life.awordlater.word.model.WordNormalizationPolicy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class AiDictionaryService {

  private final EntitlementService entitlements;
  private final SharedDictionaryService dictionary;
  private final AiGenerationCoordinator coordinator;
  private final AiQuotaService quotas;
  private final AiPublicationService publication;
  private final AiDictionaryGenerator generator;
  private final AiDictionaryValidator validator;
  private final AiContentValidationPolicy validationPolicy;
  private final AiDictionaryMapper mapper;
  private final AiProperties properties;
  private final Clock clock;

  public AiDictionaryService(
      EntitlementService entitlements,
      SharedDictionaryService dictionary,
      AiGenerationCoordinator coordinator,
      AiQuotaService quotas,
      AiPublicationService publication,
      AiDictionaryGenerator generator,
      AiDictionaryValidator validator,
      AiContentValidationPolicy validationPolicy,
      AiDictionaryMapper mapper,
      AiProperties properties,
      Clock clock) {
    this.entitlements = entitlements;
    this.dictionary = dictionary;
    this.coordinator = coordinator;
    this.quotas = quotas;
    this.publication = publication;
    this.generator = generator;
    this.validator = validator;
    this.validationPolicy = validationPolicy;
    this.mapper = mapper;
    this.properties = properties;
    this.clock = clock;
  }

  public DictionaryCompleteResponse complete(
      AccountPrincipal account, DictionaryCompleteRequest request) {
    Instant now = clock.instant();
    MembershipEvaluation evaluation = entitlements.evaluate(account.id(), now);
    if (!evaluation.membership().hasFeature(Feature.AI_WORD_COMPLETION)) {
      throw new BusinessException(ErrorCode.AI_PREMIUM_REQUIRED);
    }
    String source = LanguageTagPolicy.canonicalize(request.sourceLanguage());
    String target = LanguageTagPolicy.canonicalize(request.targetLanguage());
    String display = WordNormalizationPolicy.display(request.word());
    if (Boolean.TRUE.equals(request.confirmSpelling())) {
      if (request.confirmedWord() == null || request.confirmedWord().isBlank()) {
        throw new BusinessException(ErrorCode.VALIDATION_ERROR);
      }
      display = WordNormalizationPolicy.display(request.confirmedWord());
    }
    String normalized = WordNormalizationPolicy.normalize(display, source);
    DictionaryKey key = new DictionaryKey(normalized, source, target);
    var existing = dictionary.lookup(key);
    if (existing.isPresent()) {
      return mapper.toCompleted(existing.get(), quotas.current(account));
    }
    var lease = coordinator.claim(key);
    if (lease.isEmpty()) {
      return coordinator
          .awaitExisting(key)
          .map(content -> mapper.toCompleted(content, quotas.current(account)))
          .orElseThrow(() -> new BusinessException(ErrorCode.AI_GENERATION_IN_PROGRESS));
    }
    existing = dictionary.lookup(key);
    if (existing.isPresent()) {
      coordinator.complete(key, lease.get());
      return mapper.toCompleted(existing.get(), quotas.current(account));
    }
    AiQuotaService.Reservation reservation = null;
    boolean published = false;
    try {
      reservation = quotas.reserve(account, lease.get().attemptId());
      DictionaryGenerationResult generated =
          invokeGenerate(display, normalized, source, target, null);
      if (generated.outcome() == GenerationOutcome.SPELLING_SUGGESTION
          && !Boolean.TRUE.equals(request.confirmSpelling())) {
        quotas.release(account, reservation);
        coordinator.fail(key, lease.get());
        reservation = null;
        return mapper.toSpelling(display, generated.suggestedWord(), source, target);
      }
      if (generated.outcome() == GenerationOutcome.UNSUPPORTED) {
        throw new BusinessException(ErrorCode.AI_CONTENT_REJECTED);
      }
      if (generated.outcome() != GenerationOutcome.GENERATED) {
        throw new BusinessException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
      }
      DictionaryGenerationResult approved = validateOrCorrect(display, source, target, generated);
      ApprovedDictionaryContent content =
          publication.publishAndConsume(
              account,
              key,
              approved.displayWord(),
              approved.entryType(),
              approved.meanings(),
              generator.providerName(),
              validator.providerName(),
              reservation,
              lease.get());
      published = true;
      MembershipEvaluation after = entitlements.evaluate(account.id(), clock.instant());
      if (!after.membership().hasFeature(Feature.AI_WORD_COMPLETION)) {
        throw new BusinessException(ErrorCode.AI_PREMIUM_REQUIRED);
      }
      return mapper.toCompleted(content, quotas.current(account));
    } catch (RuntimeException exception) {
      if (!published) {
        if (reservation != null) {
          quotas.release(account, reservation);
        }
        coordinator.fail(key, lease.get());
      }
      throw exception;
    }
  }

  private DictionaryGenerationResult validateOrCorrect(
      String display, String source, String target, DictionaryGenerationResult generated) {
    requireStructure(display, source, target, generated);
    DictionaryValidationResult validation = invokeValidate(display, source, target, generated);
    if (validation.decision() == ValidationDecision.APPROVED) {
      return generated;
    }
    if (validation.decision() == ValidationDecision.PROVIDER_ERROR) {
      throw new BusinessException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
    }
    if (validation.decision() == ValidationDecision.REJECTED
        || properties.maxCorrectionAttempts() < 1) {
      throw new BusinessException(ErrorCode.AI_CONTENT_REJECTED);
    }
    DictionaryGenerationResult corrected =
        invokeGenerate(
            display,
            WordNormalizationPolicy.normalize(display, source),
            source,
            target,
            validation.feedback());
    requireStructure(display, source, target, corrected);
    DictionaryValidationResult second = invokeValidate(display, source, target, corrected);
    if (second.decision() == ValidationDecision.APPROVED) {
      return corrected;
    }
    if (second.decision() == ValidationDecision.PROVIDER_ERROR) {
      throw new BusinessException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
    }
    throw new BusinessException(ErrorCode.AI_CONTENT_REJECTED);
  }

  private void requireStructure(
      String display, String source, String target, DictionaryGenerationResult result) {
    if (!validationPolicy.structurallyValid(display, source, target, result)) {
      throw new BusinessException(ErrorCode.AI_VALIDATION_FAILED);
    }
  }

  private DictionaryGenerationResult invokeGenerate(
      String display, String normalized, String source, String target, String feedback) {
    requireNoTransaction();
    return withTimeout(
        () ->
            generator.generate(
                new DictionaryGenerationRequest(display, normalized, source, target, feedback)));
  }

  private DictionaryValidationResult invokeValidate(
      String display, String source, String target, DictionaryGenerationResult generated) {
    requireNoTransaction();
    return withTimeout(
        () ->
            validator.validate(
                new DictionaryValidationRequest(
                    display, source, target, generated.entryType(), generated.meanings())));
  }

  private <T> T withTimeout(Supplier<T> call) {
    try {
      return CompletableFuture.supplyAsync(call)
          .orTimeout(properties.providerTimeout().toMillis(), TimeUnit.MILLISECONDS)
          .join();
    } catch (CompletionException exception) {
      if (exception.getCause() instanceof RuntimeException runtime
          && !(exception.getCause() instanceof java.util.concurrent.TimeoutException)) {
        throw runtime;
      }
      throw new BusinessException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
    }
  }

  private static void requireNoTransaction() {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("AI providers must not run inside a database transaction");
    }
  }
}
