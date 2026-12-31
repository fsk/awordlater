package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.QuotaFixtures;
import life.awordlater.usage.SqlStatementCapture;
import life.awordlater.word.dto.response.WordResponse;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordRepository;
import life.awordlater.word.service.WordService;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
@Import(WordListingIT.SqlCaptureConfiguration.class)
@TestPropertySource(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
class WordListingIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired WordService wordService;
  @Autowired WordRepository words;
  @Autowired AccountRepository accounts;
  @Autowired TransactionTemplate transactions;
  @Autowired JdbcTemplate jdbc;
  @Autowired DataSource dataSource;
  @Autowired EntityManagerFactory entityManagerFactory;

  @Test
  void listingPreservesOrderCollectionsAndUsesBatchedFetches() {
    AccountPrincipal owner = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    AccountPrincipal other = QuotaFixtures.createAccount(transactions, accounts, "UTC", false);
    UUID older =
        saveWord(
            owner.id(),
            "Older",
            List.of("bir", "bir", "iki"),
            List.of("same", "same"),
            Instant.parse("2026-12-01T00:00:00Z"));
    UUID newer =
        saveWord(owner.id(), "Newer", List.of("yeni"), null, Instant.parse("2026-12-02T00:00:00Z"));
    UUID emptySynonyms =
        saveWord(
            owner.id(), "Empty", List.of("bos"), List.of(), Instant.parse("2026-12-03T00:00:00Z"));
    saveWord(
        other.id(), "Other", List.of("diger"), List.of("x"), Instant.parse("2026-12-04T00:00:00Z"));

    Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    statistics.clear();
    sql().clear();

    List<WordResponse> listed = wordService.list(owner);

    assertThat(listed)
        .extracting(item -> item.content().word())
        .containsExactly("Empty", "Newer", "Older");
    assertThat(listed.get(0).id()).isEqualTo(emptySynonyms);
    assertThat(listed.get(0).content().synonyms()).isEmpty();
    assertThat(listed.get(1).id()).isEqualTo(newer);
    assertThat(listed.get(1).content().synonyms()).isNull();
    assertThat(listed.get(2).id()).isEqualTo(older);
    assertThat(listed.get(2).content().meanings()).containsExactly("bir", "bir", "iki");
    assertThat(listed.get(2).content().synonyms()).containsExactly("same", "same");
    assertThat(sql().statements().size()).isLessThanOrEqualTo(3);
    assertThat(statistics.getEntityStatistics(WordEntity.class.getName()).getLoadCount())
        .isEqualTo(3);
    assertThat(
            sql().statements().stream()
                .map(SqlStatementCapture::normalize)
                .filter(statement -> statement.contains(" from word_meanings "))
                .count())
        .isEqualTo(1);
    assertThat(
            sql().statements().stream()
                .map(SqlStatementCapture::normalize)
                .noneMatch(
                    statement ->
                        statement.contains(" from subscriptions ")
                            || statement.contains(" from subscription_transactions ")))
        .isTrue();
  }

  private UUID saveWord(
      UUID ownerId, String word, List<String> meanings, List<String> synonyms, Instant updatedAt) {
    UUID id =
        transactions.execute(
            status ->
                words
                    .save(
                        WordEntity.builder()
                            .ownerId(ownerId)
                            .word(word)
                            .language("tr")
                            .meanings(meanings)
                            .synonyms(synonyms)
                            .build())
                    .getId());
    jdbc.update(
        "update words set created_at = ?, updated_at = ? where id = ?",
        java.sql.Timestamp.from(updatedAt),
        java.sql.Timestamp.from(updatedAt),
        id);
    return id;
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
          if (bean instanceof DataSource candidate && !(bean instanceof SqlStatementCapture)) {
            return new SqlStatementCapture(candidate);
          }
          return bean;
        }
      };
    }
  }
}
