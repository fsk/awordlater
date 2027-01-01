package life.awordlater.ai.service;

import java.util.List;
import life.awordlater.ai.model.ApprovedDictionaryContent;
import life.awordlater.ai.model.DictionaryKey;
import life.awordlater.ai.model.DictionaryMeaning;
import life.awordlater.ai.model.VocabularyEntryType;
import life.awordlater.ai.repository.GenerationCoordinatorRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AiPublicationService {

  private final SharedDictionaryService dictionary;
  private final AiQuotaService quotas;
  private final AiGenerationCoordinator coordinator;

  public AiPublicationService(
      SharedDictionaryService dictionary,
      AiQuotaService quotas,
      AiGenerationCoordinator coordinator) {
    this.dictionary = dictionary;
    this.quotas = quotas;
    this.coordinator = coordinator;
  }

  @Transactional
  public ApprovedDictionaryContent publishAndConsume(
      AccountPrincipal account,
      DictionaryKey key,
      String displayWord,
      VocabularyEntryType entryType,
      List<DictionaryMeaning> meanings,
      String generator,
      String validator,
      AiQuotaService.Reservation reservation,
      GenerationCoordinatorRepository.GenerationLease lease) {
    if (!coordinator.complete(key, lease)) {
      throw new BusinessException(ErrorCode.CONFLICT);
    }
    ApprovedDictionaryContent published =
        dictionary.publish(key, displayWord, entryType, meanings, generator, validator);
    quotas.consume(account, reservation);
    return published;
  }
}
