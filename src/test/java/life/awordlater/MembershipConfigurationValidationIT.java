package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class MembershipConfigurationValidationIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Test
  void validApprovedConfigurationStarts() {
    assertThat(POSTGRES.isRunning()).isTrue();
  }

  @Test
  void rejectsDivergentLegacyUsageLimit() {
    assertStartupFails("--awordlater.usage.daily-limit=11");
  }

  @Test
  void acceptsAlignedQuotaOverride() {
    try (var context =
        new SpringApplicationBuilder(AwordlaterApplication.class)
            .run(
                "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--awordlater.usage.daily-limit=12",
                "--awordlater.membership.free-daily-word-additions=12",
                "--awordlater.membership.free-daily-scheduled-questions=12",
                "--server.port=0")) {
      assertThat(context.isActive()).isTrue();
    }
  }

  @Test
  void rejectsInvalidChallengeTargets() {
    assertStartupFails("--awordlater.membership.free-challenge-targets=5");
  }

  @Test
  void rejectsInvalidOfflineDuration() {
    assertStartupFails("--awordlater.membership.monthly-offline-days=0");
  }

  @Test
  void rejectsMissingRequiredMembershipProperty() {
    assertStartupFails("--awordlater.membership.premium-daily-ai-generations=");
  }

  private void assertStartupFails(String property) {
    assertThatThrownBy(
            () ->
                new SpringApplicationBuilder(AwordlaterApplication.class)
                    .run(
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword(),
                        property,
                        "--server.port=0"))
        .isInstanceOf(RuntimeException.class);
  }
}
