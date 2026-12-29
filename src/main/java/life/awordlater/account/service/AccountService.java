package life.awordlater.account.service;

import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;
import life.awordlater.account.dto.request.CredentialsRequest;
import life.awordlater.account.dto.response.TokenResponse;
import life.awordlater.account.entity.AccountEntity;
import life.awordlater.account.mapper.AccountMapper;
import life.awordlater.account.mapper.SessionMapper;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.account.repository.SessionRepository;
import life.awordlater.shared.configuration.properties.SecurityProperties;
import life.awordlater.shared.configuration.properties.SessionProperties;
import life.awordlater.shared.exception.ApplicationException;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.exception.PersistenceExceptionClassifier;
import life.awordlater.shared.security.TokenService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class AccountService {

  private final AccountRepository accounts;
  private final SessionRepository sessions;
  private final PasswordEncoder passwordEncoder;
  private final TokenService tokens;
  private final AccountMapper accountMapper;
  private final SessionMapper sessionMapper;
  private final Clock clock;
  private final SessionProperties sessionProperties;
  private final SecurityProperties securityProperties;
  private final PersistenceExceptionClassifier persistence;
  private String dummyHash;

  @PostConstruct
  void initDummyHash() {
    dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
  }

  @Transactional
  public TokenResponse register(CredentialsRequest input) {
    if (!ZoneId.getAvailableZoneIds().contains(Objects.toString(input.zone(), ""))
        || passwordExceedsBcryptLimit(input.password())) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    if (accounts.existsByEmail(input.normalizedEmail())) {
      throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
    }
    try {
      AccountEntity account =
          accounts.saveAndFlush(
              accountMapper.toEntity(
                  input.normalizedEmail(),
                  passwordEncoder.encode(input.password()),
                  input.zone(),
                  false));
      return issueToken(account.getId());
    } catch (DataIntegrityViolationException exception) {
      if (persistence.duplicateEmail(exception)) {
        throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS, exception);
      }
      throw new ApplicationException(ErrorCode.DATA_INTEGRITY_ERROR, exception);
    }
  }

  @Transactional
  public TokenResponse login(CredentialsRequest input) {
    var account = accounts.findByEmail(input.normalizedEmail());
    String hash = account.map(AccountEntity::getPasswordHash).orElse(dummyHash);
    if (passwordExceedsBcryptLimit(input.password())
        || !passwordEncoder.matches(input.password(), hash)
        || account.isEmpty()) {
      throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }
    return issueToken(account.get().getId());
  }

  @Transactional
  public void logout(String authorizationHeader) {
    sessions.deleteByTokenDigest(tokens.digest(requireToken(authorizationHeader)));
  }

  private String requireToken(String authorizationHeader) {
    if (authorizationHeader == null || !authorizationHeader.matches("Bearer [a-f0-9]{64}")) {
      throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }
    return authorizationHeader.substring(7);
  }

  private TokenResponse issueToken(UUID accountId) {
    String token = tokens.issue();
    sessions.save(
        sessionMapper.toEntity(
            accountId, tokens.digest(token), clock.instant().plus(sessionProperties.ttl())));
    return new TokenResponse(token);
  }

  private boolean passwordExceedsBcryptLimit(String password) {
    return password.getBytes(StandardCharsets.UTF_8).length
        > securityProperties.bcryptMaxPasswordBytes();
  }
}
