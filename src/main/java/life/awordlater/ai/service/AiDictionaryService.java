package life.awordlater.ai.service;

import java.time.Clock;
import java.time.Instant;
import life.awordlater.ai.configuration.AiProperties;
import life.awordlater.ai.configuration.AiProviderExecutor;
import life.awordlater.ai.dto.request.DictionaryCompleteRequest;
import life.awordlater.ai.dto.response.DictionaryCompleteResponse;
import life.awordlater.ai.mapper.AiDictionaryMapper;
import life.awordlater.ai.metrics.AiMetrics;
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
import life.awordlater.ai.repository.GenerationCoordinatorRepository;
import life.awordlater.device.service.DeviceAccessService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.shared.security.AuthenticatedAccountLookup;
import life.awordlater.shared.security.TokenService;
import life.awordlater.subscription.model.Feature;
import life.awordlater.subscription.model.MembershipEvaluation;
import life.awordlater.subscription.service.EntitlementService;
import life.awordlater.word.model.LanguageTagPolicy;
import life.awordlater.word.model.WordNormalizationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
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
  private final AiProviderExecutor providers;
  private final AiMetrics metrics;
  private final DeviceAccessService deviceAccess;
  private final AuthenticatedAccountLookup sessions;
  private final TokenService tokens;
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
      AiProviderExecutor providers,
      AiMetrics metrics,
      DeviceAccessService deviceAccess,
      AuthenticatedAccountLookup sessions,
      TokenService tokens,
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
    this.providers = providers;
    this.metrics = metrics;
    this.deviceAccess = deviceAccess;
    this.sessions = sessions;
    this.tokens = tokens;
    this.clock = clock;
  }

  public DictionaryCompleteResponse complete(
      AccountPrincipal account, DictionaryCompleteRequest request) {
    Instant now = clock.instant();
    MembershipEvaluation evaluation = entitlements.evaluate(account.id(), now);
    requirePremium(evaluation);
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
      return deliver(account, existing.get());
    }
    var lease = coordinator.claim(key);
    if (lease.isEmpty()) {
      return coordinator
          .awaitExisting(key)
          .map(content -> deliver(account, content))
          .orElseThrow(() -> new BusinessException(ErrorCode.AI_GENERATION_IN_PROGRESS));
    }
    existing = dictionary.lookup(key);
    if (existing.isPresent()) {
      coordinator.complete(key, lease.get());
      return deliver(account, existing.get());
    }
    AiQuotaService.Reservation reservation = null;
    boolean published = false;
    try {
      reservation = quotas.reserve(account, lease.get().attemptId());
      metrics.generationAttempt();
      DictionaryGenerationResult generated =
          invokeGenerate(
              account, reservation, key, lease.get(), display, normalized, source, target, null);
      if (generated.outcome() == GenerationOutcome.SPELLING_SUGGESTION
          && !Boolean.TRUE.equals(request.confirmSpelling())) {
        quotas.release(account, reservation);
        coordinator.fail(key, lease.get());
        reservation = null;
        metrics.spellingSuggestion();
        revalidateDelivery(account);
        return mapper.toSpelling(display, generated.suggestedWord(), source, target);
      }
      if (generated.outcome() == GenerationOutcome.UNSUPPORTED) {
        throw new BusinessException(ErrorCode.AI_CONTENT_REJECTED);
      }
      if (generated.outcome() != GenerationOutcome.GENERATED) {
        throw new BusinessException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
      }
      DictionaryGenerationResult approved =
          validateOrCorrect(
              account, reservation, key, lease.get(), display, source, target, generated);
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
      metrics.generationSuccess();
      return deliver(account, content);
    } catch (RuntimeException exception) {
      if (!published) {
        metrics.generationFailed();
        if (reservation != null) {
          quotas.release(account, reservation);
        }
        coordinator.fail(key, lease.get());
      }
      throw exception;
    }
  }

  private DictionaryCompleteResponse deliver(
      AccountPrincipal account, ApprovedDictionaryContent content) {
    revalidateDelivery(account);
    return mapper.toCompleted(content, quotas.current(account));
  }

  private void revalidateDelivery(AccountPrincipal account) {
    requireActiveSession(account);
    deviceAccess.requireOrdinaryAccess(account.id());
    requirePremium(entitlements.evaluate(account.id(), clock.instant()));
  }

  private void requireActiveSession(AccountPrincipal account) {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication == null || !(authentication.getCredentials() instanceof String token)) {
      return;
    }
    boolean active =
        sessions.findActiveByTokenDigest(tokens.digest(token), clock.instant()).isPresent();
    if (!active) {
      throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }
  }

  private DictionaryGenerationResult validateOrCorrect(
      AccountPrincipal account,
      AiQuotaService.Reservation reservation,
      DictionaryKey key,
      GenerationCoordinatorRepository.GenerationLease lease,
      String display,
      String source,
      String target,
      DictionaryGenerationResult generated) {
    requireStructure(display, source, target, generated);
    DictionaryValidationResult validation =
        invokeValidate(account, reservation, key, lease, display, source, target, generated);
    if (validation.decision() == ValidationDecision.APPROVED) {
      return generated;
    }
    if (validation.decision() == ValidationDecision.PROVIDER_ERROR) {
      throw new BusinessException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
    }
    if (validation.decision() == ValidationDecision.REJECTED
        || properties.maxCorrectionAttempts() < 1) {
      metrics.validationRejected();
      throw new BusinessException(ErrorCode.AI_CONTENT_REJECTED);
    }
    metrics.correctionAttempt();
    DictionaryGenerationResult corrected =
        invokeGenerate(
            account,
            reservation,
            key,
            lease,
            display,
            WordNormalizationPolicy.normalize(display, source),
            source,
            target,
            validation.feedback());
    requireStructure(display, source, target, corrected);
    DictionaryValidationResult second =
        invokeValidate(account, reservation, key, lease, display, source, target, corrected);
    if (second.decision() == ValidationDecision.APPROVED) {
      return corrected;
    }
    if (second.decision() == ValidationDecision.PROVIDER_ERROR) {
      throw new BusinessException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
    }
    metrics.validationRejected();
    throw new BusinessException(ErrorCode.AI_CONTENT_REJECTED);
  }

  private void requireStructure(
      String display, String source, String target, DictionaryGenerationResult result) {
    if (!validationPolicy.structurallyValid(display, source, target, result)) {
      throw new BusinessException(ErrorCode.AI_VALIDATION_FAILED);
    }
  }

  private DictionaryGenerationResult invokeGenerate(
      AccountPrincipal account,
      AiQuotaService.Reservation reservation,
      DictionaryKey key,
      GenerationCoordinatorRepository.GenerationLease lease,
      String display,
      String normalized,
      String source,
      String target,
      String feedback) {
    requireNoTransaction();
    renewLease(account, reservation, key, lease);
    return providers.call(
        () ->
            generator.generate(
                new DictionaryGenerationRequest(display, normalized, source, target, feedback)));
  }

  private DictionaryValidationResult invokeValidate(
      AccountPrincipal account,
      AiQuotaService.Reservation reservation,
      DictionaryKey key,
      GenerationCoordinatorRepository.GenerationLease lease,
      String display,
      String source,
      String target,
      DictionaryGenerationResult generated) {
    requireNoTransaction();
    renewLease(account, reservation, key, lease);
    metrics.validationAttempt();
    return providers.call(
        () ->
            validator.validate(
                new DictionaryValidationRequest(
                    display, source, target, generated.entryType(), generated.meanings())));
  }

  private void renewLease(
      AccountPrincipal account,
      AiQuotaService.Reservation reservation,
      DictionaryKey key,
      GenerationCoordinatorRepository.GenerationLease lease) {
    if (!coordinator.renew(key, lease) || !quotas.renew(account, reservation)) {
      throw new BusinessException(ErrorCode.CONFLICT);
    }
  }

  private static void requirePremium(MembershipEvaluation evaluation) {
    if (!evaluation.membership().hasFeature(Feature.AI_WORD_COMPLETION)) {
      throw new BusinessException(ErrorCode.AI_PREMIUM_REQUIRED);
    }
  }

  private static void requireNoTransaction() {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("AI providers must not run inside a database transaction");
    }
  }
}
