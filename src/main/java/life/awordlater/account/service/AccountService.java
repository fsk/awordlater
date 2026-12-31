package life.awordlater.account.service;

import jakarta.annotation.PostConstruct;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;
import life.awordlater.account.dto.request.CredentialsRequest;
import life.awordlater.account.dto.response.TokenResponse;
import life.awordlater.account.entity.AccountEntity;
import life.awordlater.account.mapper.AccountMapper;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.account.repository.SessionRepository;
import life.awordlater.shared.configuration.properties.SecurityProperties;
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
  private final SecurityProperties securityProperties;
  private final PersistenceExceptionClassifier persistence;
  private String dummyHash;

  @PostConstruct
  void initDummyHash() {
    dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
  }

  @Transactional
  public TokenResponse register(CredentialsRequest input) {
    Objects.requireNonNull(input, "input");
    throw new BusinessException(ErrorCode.VALIDATION_ERROR);
  }

  @Transactional
  public TokenResponse login(CredentialsRequest input) {
    Objects.requireNonNull(input, "input");
    throw new BusinessException(ErrorCode.VALIDATION_ERROR);
  }

  @Transactional
  public AccountEntity createRegisteredAccount(String email, String password, String zone) {
    if (!ZoneId.getAvailableZoneIds().contains(Objects.toString(zone, ""))
        || passwordExceedsBcryptLimit(password)) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    if (accounts.existsByEmail(email)) {
      throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS);
    }
    try {
      return accounts.saveAndFlush(
          accountMapper.toEntity(email, passwordEncoder.encode(password), zone));
    } catch (DataIntegrityViolationException exception) {
      if (persistence.duplicateEmail(exception)) {
        throw new BusinessException(ErrorCode.EMAIL_ALREADY_EXISTS, exception);
      }
      throw new ApplicationException(ErrorCode.DATA_INTEGRITY_ERROR, exception);
    }
  }

  public AccountEntity authenticate(String email, String password) {
    var account = accounts.findByEmail(email);
    String hash = account.map(AccountEntity::getPasswordHash).orElse(dummyHash);
    if (passwordExceedsBcryptLimit(password)
        || !passwordEncoder.matches(password, hash)
        || account.isEmpty()) {
      throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }
    return account.get();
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

  private boolean passwordExceedsBcryptLimit(String password) {
    return password.getBytes(StandardCharsets.UTF_8).length
        > securityProperties.bcryptMaxPasswordBytes();
  }
}
