package life.awordlater.ai.service;

import java.time.Clock;
import java.util.Set;
import java.util.UUID;
import life.awordlater.ai.dto.request.DictionaryReportRequest;
import life.awordlater.ai.repository.DictionaryReportRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DictionaryReportService {

  private static final Set<String> CATEGORIES =
      Set.of(
          "INCORRECT_MEANING",
          "INCORRECT_TRANSLATION",
          "INCORRECT_SYNONYM",
          "INCORRECT_ANTONYM",
          "INCORRECT_EXAMPLE",
          "INCORRECT_PART_OF_SPEECH",
          "MISSPELLING",
          "OTHER");

  private final SharedDictionaryService dictionary;
  private final DictionaryReportRepository reports;
  private final Clock clock;

  public DictionaryReportService(
      SharedDictionaryService dictionary, DictionaryReportRepository reports, Clock clock) {
    this.dictionary = dictionary;
    this.reports = reports;
    this.clock = clock;
  }

  @Transactional
  public void report(AccountPrincipal account, UUID entryId, DictionaryReportRequest request) {
    if (!CATEGORIES.contains(request.category())) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    UUID versionId =
        dictionary
            .versionId(entryId, request.version())
            .orElseThrow(() -> new BusinessException(ErrorCode.DICTIONARY_ENTRY_NOT_FOUND));
    if (!dictionary.versionBelongsToEntry(entryId, versionId)) {
      throw new BusinessException(ErrorCode.DICTIONARY_VERSION_CONFLICT);
    }
    reports.insert(
        entryId,
        versionId,
        account.id(),
        request.category(),
        request.description(),
        clock.instant());
  }
}
