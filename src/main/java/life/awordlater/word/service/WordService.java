package life.awordlater.word.service;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.dto.request.WordRequest;
import life.awordlater.word.dto.response.WordResponse;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.mapper.WordMapper;
import life.awordlater.word.repository.WordRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WordService {

  private final WordRepository words;
  private final UsageService usage;
  private final WordMapper wordMapper;
  private final Clock clock;

  public List<WordResponse> list(AccountPrincipal account) {
    return wordMapper.toResponses(
        words.findByOwnerIdAndDeletedAtIsNullOrderByUpdatedAtDesc(account.id()));
  }

  @Transactional
  public WordResponse add(AccountPrincipal account, WordRequest request) {
    usage.chargeWordAddition(account);
    WordEntity entity = wordMapper.toEntity(request, account.id());
    return wordMapper.toResponse(words.save(entity));
  }

  @Transactional
  public WordResponse edit(AccountPrincipal account, UUID id, WordRequest request) {
    WordEntity entity =
        words
            .findByIdAndOwnerId(id, account.id())
            .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
    if (entity.recycled()) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    entity.updateContent(
        request.word(), request.language(), request.meanings(), request.synonyms());
    return wordMapper.toResponse(entity);
  }

  @Transactional
  public void remove(AccountPrincipal account, UUID id) {
    WordEntity entity =
        words
            .findByIdAndOwnerId(id, account.id())
            .orElseThrow(() -> new BusinessException(ErrorCode.WORD_NOT_FOUND));
    if (entity.recycled()) {
      throw new BusinessException(ErrorCode.WORD_NOT_FOUND);
    }
    entity.recycle(clock.instant());
    words.save(entity);
  }
}
