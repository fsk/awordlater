package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.ZoneId;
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
@org.springframework.test.context.ActiveProfiles("test")
@org.springframework.test.context.TestPropertySource(
    properties = "awordlater.payment.mock.enabled=true")
class DatasetFixtureSelectionIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired JdbcTemplate jdbc;

  @Test
  void ordinaryAccountSelectionUsesPersistedTimezonePremiumAndDictionarySize() {
    new DatasetGenerator(jdbc).generate(DatasetSpec.SMALL);
    BenchmarkAccounts accounts = new BenchmarkAccounts(jdbc);

    var first = accounts.ordinary(DatasetSpec.SMALL, 1);
    assertThat(first.dictionarySize()).isEqualTo(100);
    assertThat(first.premium()).isFalse();
    assertThat(first.zone()).isEqualTo(ZoneId.of("Europe/Istanbul"));
    assertThat(first.principal().zone()).isEqualTo(first.zone());
    assertThat(first.principal().zone()).isNotEqualTo(ZoneId.of("UTC"));

    var premium = accounts.firstPremiumOrdinary(DatasetSpec.SMALL);
    assertThat(premium.premium()).isTrue();
    assertThat(premium.dictionarySize()).isEqualTo(100);
    assertThat(premium.id()).isEqualTo(FixtureIds.ordinaryOwner(5));
  }

  @Test
  void heavyPremiumSelectionUsesTheHundredThousandWordAccount() {
    new DatasetGenerator(jdbc).generate(DatasetSpec.HEAVY_PREMIUM);
    BenchmarkAccounts accounts = new BenchmarkAccounts(jdbc);

    var ordinary = accounts.ordinary(DatasetSpec.HEAVY_PREMIUM, 1);
    var heavy = accounts.extraPremium(DatasetSpec.HEAVY_PREMIUM);

    assertThat(ordinary.dictionarySize()).isEqualTo(100);
    assertThat(heavy.id()).isEqualTo(FixtureIds.EXTRA_PREMIUM_OWNER);
    assertThat(heavy.premium()).isTrue();
    assertThat(heavy.zone()).isEqualTo(ZoneId.of("UTC"));
    assertThat(heavy.dictionarySize()).isEqualTo(100_000);
    assertThat(accounts.dictionary(DatasetSpec.HEAVY_PREMIUM, 100_000).id()).isEqualTo(heavy.id());
    assertThatThrownBy(() -> accounts.requireDictionarySize(ordinary, 100_000))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("dictionary size mismatch");
  }

  @Test
  void tenThousandWordFixtureIsSelectable() {
    new DatasetGenerator(jdbc).generate(DatasetSpec.TEN_THOUSAND);
    var account = new BenchmarkAccounts(jdbc).dictionary(DatasetSpec.TEN_THOUSAND, 10_000);
    assertThat(account.dictionarySize()).isEqualTo(10_000);
    assertThat(account.premium()).isTrue();
  }
}
