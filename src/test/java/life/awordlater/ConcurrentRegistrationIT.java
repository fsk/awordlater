package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import life.awordlater.device.dto.request.DeviceRegisterRequest;
import life.awordlater.device.model.DevicePlatform;
import life.awordlater.device.service.DeviceService;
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
class ConcurrentRegistrationIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired DeviceService devices;
  @Autowired JdbcTemplate jdbc;

  @Test
  void concurrentDuplicateRegistrationCreatesExactlyOneAccount() throws Exception {
    String email = UUID.randomUUID() + "@Example.org";
    DeviceRegisterRequest request =
        new DeviceRegisterRequest(
            email,
            UUID.randomUUID().toString(),
            "UTC",
            UUID.randomUUID(),
            "Test device",
            DevicePlatform.IOS);
    var pool = Executors.newFixedThreadPool(8);
    try {
      List<Callable<Outcome>> tasks = new ArrayList<>();
      for (int i = 0; i < 8; i++) {
        tasks.add(
            () -> {
              try {
                devices.register(request);
                return Outcome.SUCCESS;
              } catch (BusinessException exception) {
                assertThat(exception.errorCode()).isEqualTo(ErrorCode.EMAIL_ALREADY_EXISTS);
                return Outcome.CONFLICT;
              }
            });
      }
      int successes = 0;
      int conflicts = 0;
      for (Future<Outcome> future : pool.invokeAll(tasks)) {
        if (future.get() == Outcome.SUCCESS) {
          successes++;
        } else {
          conflicts++;
        }
      }
      assertThat(successes).isEqualTo(1);
      assertThat(conflicts).isEqualTo(7);
    } finally {
      pool.shutdownNow();
    }

    Integer accountCount =
        jdbc.queryForObject(
            "select count(*) from accounts where email = ?", Integer.class, email.toLowerCase());
    Integer sessionCount =
        jdbc.queryForObject(
            """
            select count(*)
            from sessions session
            join accounts account on account.id = session.owner_id
            where account.email = ?
            """,
            Integer.class,
            email.toLowerCase());
    Integer orphanSessions =
        jdbc.queryForObject(
            """
            select count(*)
            from sessions session
            left join accounts account on account.id = session.owner_id
            where account.id is null
            """,
            Integer.class);
    assertThat(accountCount).isEqualTo(1);
    assertThat(sessionCount).isEqualTo(1);
    assertThat(orphanSessions).isZero();
  }

  private enum Outcome {
    SUCCESS,
    CONFLICT
  }
}
