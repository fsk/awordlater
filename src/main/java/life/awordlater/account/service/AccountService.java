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
import life.awordlater.account.entity.SessionEntity;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.account.repository.SessionRepository;
import life.awordlater.shared.configuration.properties.SecurityProperties;
import life.awordlater.shared.configuration.properties.SessionProperties;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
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
  private final Clock clock;
  private final SessionProperties sessionProperties;
  private final SecurityProperties securityProperties;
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
      throw new BusinessException(ErrorCode.CONFLICT);
    }
    try {
      AccountEntity account =
          accounts.saveAndFlush(
              AccountEntity.builder()
                  .email(input.normalizedEmail())
                  .passwordHash(passwordEncoder.encode(input.password()))
                  .timeZone(input.zone())
                  .premium(false)
                  .build());
      return issueToken(account.getId());
    } catch (DataIntegrityViolationException exception) {
      throw new BusinessException(ErrorCode.CONFLICT, exception);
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

  public String requireToken(String authorizationHeader) {
    if (authorizationHeader == null || !authorizationHeader.matches("Bearer [a-f0-9]{64}")) {
      throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }
    return authorizationHeader.substring(7);
  }

  private TokenResponse issueToken(UUID accountId) {
    String token = tokens.issue();
    sessions.save(
        SessionEntity.builder()
            .tokenDigest(tokens.digest(token))
            .ownerId(accountId)
            .expiresAt(clock.instant().plus(sessionProperties.ttl()))
            .build());
    return new TokenResponse(token);
  }

  private boolean passwordExceedsBcryptLimit(String password) {
    return password.getBytes(StandardCharsets.UTF_8).length
        > securityProperties.bcryptMaxPasswordBytes();
  }
}
