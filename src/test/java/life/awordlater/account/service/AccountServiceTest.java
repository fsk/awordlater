package life.awordlater.account.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import life.awordlater.account.dto.request.CredentialsRequest;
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

  @Mock AccountRepository accounts;
  @Mock SessionRepository sessions;
  @Mock PasswordEncoder passwordEncoder;
  @Mock TokenService tokens;
  @Mock AccountMapper accountMapper;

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
            new SecurityProperties(12, 32, 72),
            new PersistenceExceptionClassifier());
    when(passwordEncoder.encode(anyString())).thenReturn("dummy-hash");
    service.initDummyHash();
  }

  @Test
  void legacyRegisterAndLoginFailClosed() {
    CredentialsRequest request =
        new CredentialsRequest("user@example.org", "password1", "Europe/Istanbul");
    assertThatThrownBy(() -> service.register(request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.VALIDATION_ERROR);
    assertThatThrownBy(() -> service.login(request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.VALIDATION_ERROR);
    verify(accounts, never()).saveAndFlush(any());
  }

  @Test
  void createRegisteredAccountNormalizesThroughCaller() {
    AccountEntity entity =
        AccountEntity.builder()
            .email("user@example.org")
            .passwordHash("encoded")
            .timeZone("Europe/Istanbul")
            .build();
    when(accounts.existsByEmail("user@example.org")).thenReturn(false);
    when(passwordEncoder.encode("password1")).thenReturn("encoded");
    when(accountMapper.toEntity("user@example.org", "encoded", "Europe/Istanbul"))
        .thenReturn(entity);
    when(accounts.saveAndFlush(entity)).thenReturn(entity);

    assertThat(service.createRegisteredAccount("user@example.org", "password1", "Europe/Istanbul"))
        .isSameAs(entity);
  }

  @Test
  void registerRejectsInvalidZoneAndOversizedUtf8Password() {
    assertValidation("Not/AZone", "password1");
    String multiByte = "é".repeat(37);
    assertThat(multiByte.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(72);
    assertValidation("UTC", multiByte);
    verify(accounts, never()).saveAndFlush(any());
  }

  @Test
  void registerAcceptsPasswordAtBcryptByteLimit() {
    String password = "a".repeat(72);
    AccountEntity entity =
        AccountEntity.builder()
            .email("user@example.org")
            .passwordHash("encoded")
            .timeZone("UTC")
            .build();
    when(accounts.existsByEmail("user@example.org")).thenReturn(false);
    when(passwordEncoder.encode(password)).thenReturn("encoded");
    when(accountMapper.toEntity("user@example.org", "encoded", "UTC")).thenReturn(entity);
    when(accounts.saveAndFlush(entity)).thenReturn(entity);

    assertThat(service.createRegisteredAccount("user@example.org", password, "UTC"))
        .isSameAs(entity);
  }

  @Test
  void duplicateNormalizedEmailIsRejectedBeforeInsert() {
    when(accounts.existsByEmail("user@example.org")).thenReturn(true);

    assertThatThrownBy(
            () -> service.createRegisteredAccount("user@example.org", "password1", "UTC"))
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
            () -> service.createRegisteredAccount("user@example.org", "password1", "UTC"))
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
            () -> service.createRegisteredAccount("user@example.org", "password1", "UTC"))
        .isInstanceOf(ApplicationException.class)
        .extracting(exception -> ((ApplicationException) exception).errorCode())
        .isEqualTo(ErrorCode.DATA_INTEGRITY_ERROR);
  }

  @Test
  void loginUnknownAccountAndWrongPasswordStayUnauthorized() {
    when(accounts.findByEmail("missing@example.org")).thenReturn(Optional.empty());
    when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);

    assertUnauthorized("missing@example.org");

    AccountEntity entity =
        AccountEntity.builder()
            .email("user@example.org")
            .passwordHash("encoded")
            .timeZone("UTC")
            .build();
    when(accounts.findByEmail("user@example.org")).thenReturn(Optional.of(entity));
    assertUnauthorized("user@example.org");
  }

  @Test
  void successfulAuthenticationReturnsAccount() {
    AccountEntity entity =
        AccountEntity.builder()
            .email("user@example.org")
            .passwordHash("encoded")
            .timeZone("UTC")
            .build();
    when(accounts.findByEmail("user@example.org")).thenReturn(Optional.of(entity));
    when(passwordEncoder.matches("password1", "encoded")).thenReturn(true);

    assertThat(service.authenticate("user@example.org", "password1")).isSameAs(entity);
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
            .build();
    when(accounts.existsByEmail("user@example.org")).thenReturn(false);
    when(passwordEncoder.encode("password1")).thenReturn("encoded");
    when(accountMapper.toEntity("user@example.org", "encoded", "UTC")).thenReturn(entity);
  }

  private static PSQLException postgres(String sqlState, String constraint) {
    String payload = "SERROR\0C" + sqlState + "\0Mfailure\0n" + constraint + "\0\0";
    return new PSQLException(new ServerErrorMessage(payload));
  }

  private void assertValidation(String zone, String password) {
    assertThatThrownBy(() -> service.createRegisteredAccount("user@example.org", password, zone))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.VALIDATION_ERROR);
  }

  private void assertUnauthorized(String email) {
    assertThatThrownBy(() -> service.authenticate(email, "password1"))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.UNAUTHORIZED);
  }
}
