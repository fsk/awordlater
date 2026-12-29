package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.service.PlanService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.SqlStatementCapture;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordRepository;
import org.hibernate.Session;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import({FixedClockConfiguration.class, WordIdProjectionIT.SqlCaptureConfiguration.class})
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class WordIdProjectionIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired AccountRepository accounts;
  @Autowired PlanService planService;
  @Autowired WordRepository words;
  @Autowired TransactionTemplate transactions;
  @Autowired EntityManager entityManager;
  @Autowired DataSource dataSource;

  @Test
  void findIdsByOwnerIdSelectsIdentifiersWithoutLoadingEntitiesOrCollections() {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    AccountPrincipal other = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    UUID firstId =
        saveWord(
            owner.id(), "Eventually", List.of("Sonunda", "Nihayetinde"), List.of("Ultimately"));
    UUID secondId = saveWord(owner.id(), "Later", List.of("Sonra"), null);
    saveWord(other.id(), "Other", List.of("Diger"), List.of("Else"));

    transactions.executeWithoutResult(
        status -> {
          Statistics statistics = statistics();
          statistics.clear();
          sql().clear();
          entityManager.clear();

          List<UUID> ids = words.findIdsByOwnerId(owner.id());

          assertThat(ids).containsExactlyInAnyOrder(firstId, secondId);
          assertThat(statistics.getEntityStatistics(WordEntity.class.getName()).getLoadCount())
              .isZero();
          assertThat(statistics.getCollectionLoadCount()).isZero();
          assertThat(statistics.getCollectionFetchCount()).isZero();
          assertThat(
                  entityManager
                      .unwrap(SessionImplementor.class)
                      .getPersistenceContext()
                      .getEntitiesByKey()
                      .values())
              .noneMatch(WordEntity.class::isInstance);

          List<String> wordSelects =
              sql().statements().stream()
                  .map(SqlStatementCapture::normalize)
                  .filter(
                      statement ->
                          statement.startsWith("select ") && statement.contains(" from words "))
                  .toList();
          assertThat(wordSelects).hasSize(1);
          String selectClause = wordSelects.getFirst().split(" from ")[0];
          assertThat(selectClause).contains(".id");
          assertThat(selectClause).doesNotContain("created_at");
          assertThat(selectClause).doesNotContain("owner_id");
          assertThat(selectClause).doesNotContain("synonyms_specified");
          assertThat(selectClause).doesNotContain(",");
          assertThat(sql().statements().stream().map(SqlStatementCapture::normalize))
              .noneMatch(
                  statement ->
                      statement.contains(" from word_meanings ")
                          || statement.contains(" from word_synonyms "));
        });
  }

  @Test
  void findIdsByOwnerIdReturnsEmptyListWhenDictionaryIsEmpty() {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);

    assertThat(words.findIdsByOwnerId(owner.id())).isEmpty();
  }

  @Test
  void planCreationStillConflictsWhenDictionaryIsEmpty() {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);

    assertThatThrownBy(
            () ->
                planService.createOrReplay(
                    owner,
                    UUID.randomUUID(),
                    new PlanRequest(FixedClockConfiguration.PLAN_START, 12, 2)))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.EMPTY_DICTIONARY);
  }

  private UUID saveWord(UUID ownerId, String word, List<String> meanings, List<String> synonyms) {
    return transactions.execute(
        status ->
            words
                .save(
                    WordEntity.builder()
                        .ownerId(ownerId)
                        .word(word)
                        .language(null)
                        .meanings(meanings)
                        .synonyms(synonyms)
                        .build())
                .getId());
  }

  private Statistics statistics() {
    return entityManager.unwrap(Session.class).getSessionFactory().getStatistics();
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
          if (bean instanceof DataSource dataSource && !(bean instanceof SqlStatementCapture)) {
            return new SqlStatementCapture(dataSource);
          }
          return bean;
        }
      };
    }
  }
}
