package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.account.repository.SessionRepository;
import life.awordlater.device.dto.request.DeviceLoginRequest;
import life.awordlater.device.dto.request.DeviceRegisterRequest;
import life.awordlater.device.model.DevicePlatform;
import life.awordlater.device.service.DeviceService;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.shared.security.TokenService;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.SqlStatementCapture;
import life.awordlater.word.dto.request.SenseRequest;
import life.awordlater.word.dto.request.VocabularyWordRequest;
import life.awordlater.word.service.VocabularyService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
@Import({
  FixedClockConfiguration.class,
  DeviceVocabularySqlMeasurementIT.SqlCaptureConfiguration.class
})
@TestPropertySource(properties = "awordlater.payment.mock.enabled=true")
class DeviceVocabularySqlMeasurementIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired DeviceService devices;
  @Autowired VocabularyService vocabulary;
  @Autowired life.awordlater.word.service.VocabularyQueryService queries;
  @Autowired life.awordlater.word.service.RecycleBinService recycleBin;
  @Autowired SessionRepository sessions;
  @Autowired TokenService tokens;
  @Autowired AccountRepository accounts;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;

  @BeforeEach
  void clear() {
    sql().clear();
  }

  @Test
  void deviceAndVocabularyOperationsStayBounded() {
    String email = UUID.randomUUID() + "@example.org";
    String password = UUID.randomUUID().toString();
    UUID installationId = UUID.randomUUID();
    sql().clear();
    var registered =
        devices.register(
            new DeviceRegisterRequest(
                email, password, "UTC", installationId, "Phone", DevicePlatform.IOS));
    int registerPrepared = sql().preparedStatements();
    UUID ownerId =
        jdbc.queryForObject("select id from accounts where email = ?", UUID.class, email);
    AccountPrincipal account = new AccountPrincipal(ownerId, java.time.ZoneOffset.UTC);

    sql().clear();
    sessions.findActiveAccount(tokens.digest(registered.token()), FixedClockConfiguration.NOW);
    int authPrepared = sql().preparedStatements();

    sql().clear();
    devices.login(
        new DeviceLoginRequest(
            email,
            password,
            installationId,
            registered.deviceCredential(),
            "Phone",
            DevicePlatform.IOS));
    int sameDevicePrepared = sql().preparedStatements();

    sql().clear();
    devices.list(account, "Bearer " + registered.token());
    int listPrepared = sql().preparedStatements();

    sql().clear();
    vocabulary.add(account, simple("abandon"));
    int simpleCreate = sql().preparedStatements();

    sql().clear();
    vocabulary.add(
        account,
        new VocabularyWordRequest(
            "leave", "en", "tr", List.of(sense("ayrılmak"), sense("bırakmak"))));
    int multiSense = sql().preparedStatements();

    sql().clear();
    vocabulary.add(
        account,
        new VocabularyWordRequest(
            "retain",
            "en",
            "tr",
            List.of(
                new SenseRequest(
                    "tutmak",
                    List.of("keep"),
                    List.of("saklamak"),
                    List.of("abandon"),
                    List.of("bırakmak"),
                    List.of()))));
    int relations = sql().preparedStatements();

    sql().clear();
    queries.lookupDuplicate(account, simple("abandon"));
    int duplicate = sql().preparedStatements();

    UUID recycled = vocabulary.add(account, simple("recycle-me")).id();
    recycleBin.recycle(account, recycled);
    sql().clear();
    recycleBin.restore(account, recycled);
    int restore = sql().preparedStatements();

    sql().clear();
    queries.list(account, 50, 0, null);
    int listWords = sql().preparedStatements();

    recycleBin.recycle(account, recycled);
    sql().clear();
    queries.recycleBin(account, 50, 0);
    int recycleList = sql().preparedStatements();

    sql().clear();
    queries.eligiblePlanWordIds(ownerId, freeSnapshot());
    int planIds = sql().preparedStatements();

    System.out.printf(
        "DEVICE_VOCAB_SQL register=%d auth=%d sameDevice=%d deviceList=%d simpleCreate=%d multiSense=%d relations=%d duplicate=%d restore=%d listWords=%d recycleList=%d planIds=%d%n",
        registerPrepared,
        authPrepared,
        sameDevicePrepared,
        listPrepared,
        simpleCreate,
        multiSense,
        relations,
        duplicate,
        restore,
        listWords,
        recycleList,
        planIds);

    assertThat(authPrepared).isLessThanOrEqualTo(3);
    assertThat(duplicate).isLessThanOrEqualTo(4);
    assertThat(planIds).isLessThanOrEqualTo(4);
    assertThat(listWords).isLessThanOrEqualTo(12);
  }

  @Test
  void vocabularyListingDoesNotGrowLinearlyWithUnrelatedCollections() {
    for (int size : List.of(10, 1000, 10000)) {
      AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
      jdbc.update(
          """
          insert into words(
              id, owner_id, word, normalized_word, source_language, target_language,
              created_at, updated_at, version)
          select gen_random_uuid(), ?, 'w' || g, 'w' || g, 'en', 'tr', now(), now(), 0
          from generate_series(1, ?) g
          """,
          owner.id(),
          size);
      sql().clear();
      queries.list(owner, 50, 0, null);
      int prepared = sql().preparedStatements();
      System.out.printf("VOCAB_LIST size=%d prepared=%d%n", size, prepared);
      assertThat(prepared).isLessThanOrEqualTo(12);
    }
  }

  private static life.awordlater.subscription.model.MembershipSnapshot freeSnapshot() {
    life.awordlater.subscription.model.UsageLimit limited =
        life.awordlater.subscription.model.UsageLimit.limited(10);
    return life.awordlater.subscription.model.MembershipSnapshot.free(
        new life.awordlater.subscription.model.MembershipLimits(
            limited,
            limited,
            life.awordlater.subscription.model.UsageLimit.limited(0),
            life.awordlater.subscription.model.UsageLimit.limited(1),
            life.awordlater.subscription.model.UsageLimit.limited(1),
            life.awordlater.subscription.model.UsageLimit.limited(1),
            List.of(10),
            10));
  }

  private static VocabularyWordRequest simple(String word) {
    return new VocabularyWordRequest(word, "en", "tr", List.of(sense("anlam")));
  }

  private static SenseRequest sense(String meaning) {
    return new SenseRequest(meaning, List.of(), List.of(), List.of(), List.of(), List.of());
  }

  private SqlStatementCapture sql() {
    return (SqlStatementCapture) dataSource;
  }

  @TestConfiguration
  static class SqlCaptureConfiguration {
    @Bean
    static BeanPostProcessor sqlCaptureProcessor() {
      return new BeanPostProcessor() {
        @Override
        public Object postProcessAfterInitialization(Object bean, String beanName) {
          if (bean instanceof DataSource captured && !(bean instanceof SqlStatementCapture)) {
            return new SqlStatementCapture(captured);
          }
          return bean;
        }
      };
    }
  }
}
