package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import life.awordlater.account.dto.request.CredentialsRequest;
import life.awordlater.account.service.AccountService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class RegistrationRollbackIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountService accounts;
  @Autowired JdbcTemplate jdbc;

  @Test
  void duplicateRegistrationDoesNotLeaveASecondAccountOrSession() {
    String email = UUID.randomUUID() + "@example.org";
    CredentialsRequest request = new CredentialsRequest(email, UUID.randomUUID().toString(), "UTC");
    accounts.register(request);

    assertThatThrownBy(() -> accounts.register(request))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS);

    assertThat(count("select count(*) from accounts where email = ?", email)).isEqualTo(1);
    assertThat(
            count(
                """
                select count(*)
                from sessions session
                join accounts account on account.id = session.owner_id
                where account.email = ?
                """,
                email))
        .isEqualTo(1);
  }

  @Test
  void invalidZoneDoesNotPersistAnAccount() {
    String email = UUID.randomUUID() + "@example.org";
    assertThatThrownBy(
            () ->
                accounts.register(
                    new CredentialsRequest(email, UUID.randomUUID().toString(), "Not/AZone")))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.VALIDATION_ERROR);
    assertThat(count("select count(*) from accounts where email = ?", email)).isZero();
  }

  private int count(String sql, String email) {
    Integer value = jdbc.queryForObject(sql, Integer.class, email);
    return value == null ? 0 : value;
  }
}
