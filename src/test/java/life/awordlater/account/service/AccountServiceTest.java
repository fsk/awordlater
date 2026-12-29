package life.awordlater.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AccountServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-27T12:00:00Z");

  @Mock AccountRepository accounts;
  @Mock SessionRepository sessions;
  @Mock PasswordEncoder passwordEncoder;
  @Mock TokenService tokens;
  @Mock AccountMapper accountMapper;
  @Mock SessionMapper sessionMapper;

  private AccountService service;

  @BeforeEach
  void setUp() {
    service =
        new AccountService(
            accounts,
            sessions,
            passwordEncoder,
            tokens,
            accountMapper,
            sessionMapper,
            Clock.fixed(NOW, ZoneOffset.UTC),
            new SessionProperties(Duration.ofDays(30)),
            new SecurityProperties(12, 32, 72),
            new PersistenceExceptionClassifier());
    when(passwordEncoder.encode(anyString())).thenReturn("dummy-hash");
    service.initDummyHash();
  }

  @Test
  void registerNormalizesEmailAndIssuesToken() {
    CredentialsRequest request =
        new CredentialsRequest("User@Example.ORG", "password1", "Europe/Istanbul");
    AccountEntity entity =
        AccountEntity.builder()
            .email("user@example.org")
            .passwordHash("encoded")
            .timeZone("Europe/Istanbul")
            .premium(false)
            .build();
    when(accounts.existsByEmail("user@example.org")).thenReturn(false);
    when(passwordEncoder.encode("password1")).thenReturn("encoded");
    when(accountMapper.toEntity("user@example.org", "encoded", "Europe/Istanbul", false))
        .thenReturn(entity);
    when(accounts.saveAndFlush(entity)).thenReturn(entity);
    when(tokens.issue()).thenReturn("a".repeat(64));
    when(tokens.digest("a".repeat(64))).thenReturn("digest");
    when(sessionMapper.toEntity(any(), anyString(), any())).thenReturn(null);

    TokenResponse response = service.register(request);

    assertThat(response.token()).isEqualTo("a".repeat(64));
    verify(accounts).existsByEmail("user@example.org");
  }

  @Test
  void registerRejectsInvalidZoneAndOversizedUtf8Password() {
    assertValidation(new CredentialsRequest("user@example.org", "password1", "Not/AZone"));
    String multiByte = "é".repeat(37);
    assertThat(multiByte.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(72);
    assertValidation(new CredentialsRequest("user@example.org", multiByte, "UTC"));
    verify(accounts, never()).saveAndFlush(any());
  }

  @Test
  void registerAcceptsPasswordAtBcryptByteLimit() {
    String password = "a".repeat(72);
    CredentialsRequest request = new CredentialsRequest("user@example.org", password, "UTC");
    AccountEntity entity =
        AccountEntity.builder()
            .email("user@example.org")
            .passwordHash("encoded")
            .timeZone("UTC")
            .premium(false)
            .build();
    when(accounts.existsByEmail("user@example.org")).thenReturn(false);
    when(passwordEncoder.encode(password)).thenReturn("encoded");
    when(accountMapper.toEntity("user@example.org", "encoded", "UTC", false)).thenReturn(entity);
    when(accounts.saveAndFlush(entity)).thenReturn(entity);
    when(tokens.issue()).thenReturn("b".repeat(64));
    when(tokens.digest("b".repeat(64))).thenReturn("digest");

    assertThat(service.register(request).token()).hasSize(64);
  }

  @Test
  void duplicateNormalizedEmailIsRejectedBeforeInsert() {
    when(accounts.existsByEmail("user@example.org")).thenReturn(true);

    assertThatThrownBy(
            () -> service.register(new CredentialsRequest("User@Example.org", "password1", "UTC")))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS);
  }

  @Test
  void concurrentDuplicateEmailFromUniqueConstraintIsRejected() {
    stubRegisterInsert();
    when(accounts.saveAndFlush(any()))
        .thenThrow(
            new DataIntegrityViolationException(
                "write failed", postgres("23505", "uq_accounts_email")));

    assertThatThrownBy(
            () -> service.register(new CredentialsRequest("user@example.org", "password1", "UTC")))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS);
  }

  @Test
  void unexpectedIntegrityFailureStaysAnInternalError() {
    stubRegisterInsert();
    when(accounts.saveAndFlush(any()))
        .thenThrow(
            new DataIntegrityViolationException("write failed", postgres("23505", "uq_other")));

    assertThatThrownBy(
            () -> service.register(new CredentialsRequest("user@example.org", "password1", "UTC")))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).errorCode())
        .isEqualTo(ErrorCode.DATA_INTEGRITY_ERROR);
  }

  @Test
  void loginUnknownAccountAndWrongPasswordStayUnauthorized() {
    when(accounts.findByEmail("missing@example.org")).thenReturn(Optional.empty());
    when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

    assertUnauthorized(new CredentialsRequest("missing@example.org", "password1", "UTC"));

    AccountEntity entity =
        AccountEntity.builder()
            .email("user@example.org")
            .passwordHash("encoded")
            .timeZone("UTC")
            .premium(false)
            .build();
    when(accounts.findByEmail("user@example.org")).thenReturn(Optional.of(entity));
    assertUnauthorized(new CredentialsRequest("user@example.org", "password1", "UTC"));
  }

  @Test
  void successfulLoginIssuesToken() {
    AccountEntity entity =
        AccountEntity.builder()
            .email("user@example.org")
            .passwordHash("encoded")
            .timeZone("UTC")
            .premium(false)
            .build();
    when(accounts.findByEmail("user@example.org")).thenReturn(Optional.of(entity));
    when(passwordEncoder.matches("password1", "encoded")).thenReturn(true);
    when(tokens.issue()).thenReturn("c".repeat(64));
    when(tokens.digest("c".repeat(64))).thenReturn("digest");

    assertThat(
            service.login(new CredentialsRequest("User@Example.org", "password1", "UTC")).token())
        .isEqualTo("c".repeat(64));
  }

  @Test
  void logoutRequiresWellFormedBearerToken() {
    assertThatThrownBy(() -> service.logout(null))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.UNAUTHORIZED);
    when(tokens.digest("d".repeat(64))).thenReturn("digest");

    service.logout("Bearer " + "d".repeat(64));

    ArgumentCaptor<String> digest = ArgumentCaptor.forClass(String.class);
    verify(sessions).deleteByTokenDigest(digest.capture());
    assertThat(digest.getValue()).isEqualTo("digest");
  }

  private void stubRegisterInsert() {
    AccountEntity entity =
        AccountEntity.builder()
            .email("user@example.org")
            .passwordHash("encoded")
            .timeZone("UTC")
            .premium(false)
            .build();
    when(accounts.existsByEmail("user@example.org")).thenReturn(false);
    when(passwordEncoder.encode("password1")).thenReturn("encoded");
    when(accountMapper.toEntity("user@example.org", "encoded", "UTC", false)).thenReturn(entity);
  }

  private static PSQLException postgres(String sqlState, String constraint) {
    String payload = "SERROR\0C" + sqlState + "\0Mfailure\0n" + constraint + "\0\0";
    return new PSQLException(new ServerErrorMessage(payload));
  }

  private void assertValidation(CredentialsRequest request) {
    assertThatThrownBy(() -> service.register(request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.VALIDATION_ERROR);
  }

  private void assertUnauthorized(CredentialsRequest request) {
    assertThatThrownBy(() -> service.login(request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.UNAUTHORIZED);
  }
}
