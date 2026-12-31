package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.UUID;
import javax.sql.DataSource;
import life.awordlater.shared.exception.PersistenceExceptionClassifier;
import life.awordlater.shared.exception.PersistenceFailure;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class PersistenceClassificationIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired JdbcTemplate jdbc;
  @Autowired PersistenceExceptionClassifier classifier;
  @Autowired DataSource dataSource;

  @Test
  void classifiesRealPostgresConstraintFailures() {
    UUID accountId = UUID.randomUUID();
    String email = accountId + "@example.org";
    jdbc.update(
        """
        insert into accounts(
            id, email, password_hash, time_zone, created_at, updated_at, version)
        values (?, ?, 'hash', 'UTC', now(), now(), 0)
        """,
        accountId,
        email);

    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    insert into accounts(
                        id, email, password_hash, time_zone, created_at, updated_at, version)
                    values (?, ?, 'hash', 'UTC', now(), now(), 0)
                    """,
                    UUID.randomUUID(),
                    email))
        .isInstanceOf(DataIntegrityViolationException.class)
        .satisfies(
            exception -> {
              PersistenceFailure failure = classifier.classify(exception);
              assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.DUPLICATE_EMAIL);
              assertThat(failure.constraintName()).isEqualTo("uq_accounts_email");
              assertThat(failure.sqlState()).isEqualTo("23505");
            });

    String digest = "digest-" + accountId;
    jdbc.update(
        """
        insert into sessions(id, token_digest, owner_id, expires_at, created_at, updated_at)
        values (gen_random_uuid(), ?, ?, now() + interval '1 day', now(), now())
        """,
        digest,
        accountId);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    insert into sessions(id, token_digest, owner_id, expires_at, created_at, updated_at)
                    values (gen_random_uuid(), ?, ?, now() + interval '1 day', now(), now())
                    """,
                    digest,
                    accountId))
        .isInstanceOf(DataIntegrityViolationException.class)
        .satisfies(
            exception -> {
              PersistenceFailure failure = classifier.classify(exception);
              assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.UNIQUE_VIOLATION);
              assertThat(failure.constraintName()).isEqualTo("uq_sessions_token_digest");
              assertThat(failure.expectedBusinessConflict()).isFalse();
            });

    assertThatThrownBy(
            () ->
                jdbc.update(
                    """
                    insert into words(
                        id, owner_id, word, normalized_word, source_language, target_language,
                        created_at, updated_at, version)
                    values (gen_random_uuid(), ?, 'Eventually', 'eventually', 'en', 'tr', now(), now(), 0)
                    """,
                    UUID.randomUUID()))
        .isInstanceOf(DataIntegrityViolationException.class)
        .satisfies(
            exception ->
                assertThat(classifier.classify(exception).kind())
                    .isEqualTo(PersistenceFailure.Kind.FOREIGN_KEY));

    UUID wordId = UUID.randomUUID();
    jdbc.update(
        """
        insert into words(
            id, owner_id, word, normalized_word, source_language, target_language,
            created_at, updated_at, version)
        values (?, ?, 'Eventually', 'eventually', 'en', 'tr', now(), now(), 0)
        """,
        wordId,
        accountId);
    assertThatThrownBy(
            () ->
                jdbc.update(
                    "insert into word_senses(word_id, position, meaning) values (?, 0, '   ')",
                    wordId))
        .isInstanceOf(DataIntegrityViolationException.class)
        .satisfies(
            exception -> {
              PersistenceFailure failure = classifier.classify(exception);
              assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.CHECK_VIOLATION);
              assertThat(failure.constraintName()).isEqualTo("ck_word_senses_meaning_not_blank");
            });
  }

  @Test
  void classifiesJdbcBatchUniqueViolation() throws Exception {
    UUID accountId = UUID.randomUUID();
    String email = accountId + "@example.org";
    jdbc.update(
        """
        insert into accounts(
            id, email, password_hash, time_zone, created_at, updated_at, version)
        values (?, ?, 'hash', 'UTC', now(), now(), 0)
        """,
        accountId,
        email);

    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                """
                insert into accounts(
                    id, email, password_hash, time_zone, created_at, updated_at, version)
                values (?, ?, 'hash', 'UTC', now(), now(), 0)
                """)) {
      statement.setObject(1, UUID.randomUUID());
      statement.setString(2, UUID.randomUUID() + "@example.org");
      statement.addBatch();
      statement.setObject(1, UUID.randomUUID());
      statement.setString(2, email);
      statement.addBatch();
      assertThatThrownBy(statement::executeBatch)
          .satisfies(
              exception -> {
                PersistenceFailure failure = classifier.classify(exception);
                assertThat(failure.sqlState()).isEqualTo("23505");
                assertThat(failure.constraintName()).isEqualTo("uq_accounts_email");
                assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.DUPLICATE_EMAIL);
              });
    }
  }
}
