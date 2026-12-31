package life.awordlater.shared.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.BatchUpdateException;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

class PersistenceExceptionClassifierTest {

  private final PersistenceExceptionClassifier classifier = new PersistenceExceptionClassifier();

  @Test
  void classifiesUniqueViolationWithoutConstraintAsUnknownUnique() {
    PersistenceFailure failure =
        classifier.classify(
            new DataIntegrityViolationException("write failed", new SQLException("x", "23505")));

    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.UNIQUE_VIOLATION);
    assertThat(failure.sqlState()).isEqualTo("23505");
    assertThat(failure.constraintName()).isNull();
    assertThat(failure.expectedBusinessConflict()).isFalse();
  }

  @Test
  void classifiesForeignKeyAndCheckViolations() {
    assertThat(classifier.classify(new SQLException("fk", "23503")).kind())
        .isEqualTo(PersistenceFailure.Kind.FOREIGN_KEY);
    assertThat(classifier.classify(new SQLException("check", "23514")).kind())
        .isEqualTo(PersistenceFailure.Kind.CHECK_VIOLATION);
    assertThat(classifier.classify(new SQLException("null", "23502")).kind())
        .isEqualTo(PersistenceFailure.Kind.NOT_NULL);
  }

  @Test
  void classifiesConcurrencyAndConnectionFailures() {
    assertThat(classifier.classify(new SQLException("serial", "40001")).kind())
        .isEqualTo(PersistenceFailure.Kind.SERIALIZATION);
    assertThat(classifier.classify(new SQLException("deadlock", "40P01")).kind())
        .isEqualTo(PersistenceFailure.Kind.DEADLOCK);
    assertThat(classifier.classify(new SQLException("lock", "55P03")).kind())
        .isEqualTo(PersistenceFailure.Kind.LOCK_NOT_AVAILABLE);
    assertThat(classifier.classify(new SQLException("conn", "08006")).kind())
        .isEqualTo(PersistenceFailure.Kind.CONNECTION);
    assertThat(classifier.classify(new CannotGetJdbcConnectionException("down")).kind())
        .isEqualTo(PersistenceFailure.Kind.CONNECTION);
    assertThat(classifier.classify(new CannotCreateTransactionException("tx")).kind())
        .isEqualTo(PersistenceFailure.Kind.CONNECTION);
    assertThat(classifier.classify(new DataAccessResourceFailureException("down")).kind())
        .isEqualTo(PersistenceFailure.Kind.CONNECTION);
  }

  @Test
  void nullThrowableStaysUnknown() {
    PersistenceFailure failure = classifier.classify(null);

    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.UNKNOWN);
    assertThat(failure.sqlState()).isNull();
  }

  @Test
  void prefersLaterPostgresConstraintOverEarlierGenericSqlState() {
    SQLException generic = new SQLException("fk", "23503");
    generic.setNextException(postgres("23505", "uq_accounts_email"));

    PersistenceFailure failure = classifier.classify(generic);

    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.DUPLICATE_EMAIL);
    assertThat(failure.sqlState()).isEqualTo("23505");
    assertThat(failure.constraintName()).isEqualTo("uq_accounts_email");
  }

  @Test
  void prefersLaterPostgresSqlStateOverEarlierGenericSqlState() {
    SQLException generic = new SQLException("fk", "23503");
    generic.setNextException(postgres("23505", null));

    PersistenceFailure failure = classifier.classify(generic);

    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.UNIQUE_VIOLATION);
    assertThat(failure.sqlState()).isEqualTo("23505");
    assertThat(failure.constraintName()).isNull();
  }

  @Test
  void missingSqlStateAndUnknownPersistenceStayUnknown() {
    PersistenceFailure missing =
        classifier.classify(new DataIntegrityViolationException("no sqlstate"));
    PersistenceFailure unknown = classifier.classify(new IllegalStateException("boom"));

    assertThat(missing.kind()).isEqualTo(PersistenceFailure.Kind.UNKNOWN);
    assertThat(missing.sqlState()).isNull();
    assertThat(unknown.kind()).isEqualTo(PersistenceFailure.Kind.UNKNOWN);
  }

  @Test
  void duplicateWordRecognizesTheNormalizedPairConstraint() {
    assertThat(classifier.duplicateWord(postgres("23505", "uq_words_owner_normalized_pair")))
        .isTrue();
    assertThat(classifier.duplicateWord(postgres("23505", "uq_accounts_email"))).isFalse();
    assertThat(classifier.duplicateWord(new SQLException("unique", "23505"))).isFalse();
  }

  @Test
  void walksNestedCausesWithoutUsingMessageText() {
    SQLException sql = new SQLException("duplicate key value violates unique constraint", "23505");
    RuntimeException nested = new RuntimeException("wrapper", sql);

    PersistenceFailure failure = classifier.classify(nested);

    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.UNIQUE_VIOLATION);
    assertThat(classifier.duplicateEmail(nested)).isFalse();
  }

  @Test
  void keepsSqlStateAndConstraintOnTheSamePostgresException() {
    SQLException first = new SQLException("generic unique", "23505");
    PSQLException postgres = postgres("23505", "uq_accounts_email");
    first.setNextException(postgres);
    DataIntegrityViolationException wrapper =
        new DataIntegrityViolationException("write failed", first);

    PersistenceFailure failure = classifier.classify(wrapper);

    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.DUPLICATE_EMAIL);
    assertThat(failure.sqlState()).isEqualTo("23505");
    assertThat(failure.constraintName()).isEqualTo("uq_accounts_email");
  }

  @Test
  void doesNotBorrowConstraintFromUnrelatedSqlException() {
    SQLException uniqueWithoutConstraint = new SQLException("unique", "23505");
    SQLException foreignKey = postgres("23503", "fk_words_owner");
    uniqueWithoutConstraint.setNextException(foreignKey);

    PersistenceFailure failure = classifier.classify(uniqueWithoutConstraint);

    assertThat(failure.sqlState()).isEqualTo("23503");
    assertThat(failure.constraintName()).isEqualTo("fk_words_owner");
    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.FOREIGN_KEY);
  }

  @Test
  void classifiesKnownPlanAndSessionConstraints() {
    assertThat(classifier.classify(postgres("23505", "uq_plans_owner_client_plan")).kind())
        .isEqualTo(PersistenceFailure.Kind.PLAN_IDEMPOTENCY);
    PersistenceFailure session = classifier.classify(postgres("23505", "uq_sessions_token_digest"));
    assertThat(session.kind()).isEqualTo(PersistenceFailure.Kind.UNIQUE_VIOLATION);
    assertThat(session.expectedBusinessConflict()).isFalse();
  }

  @Test
  void walksBatchUpdateAndTransactionWrappers() {
    PSQLException postgres = postgres("23505", "uq_accounts_email");
    BatchUpdateException batch = new BatchUpdateException("batch", "23505", new int[] {1});
    batch.setNextException(postgres);
    TransactionSystemException transaction = new TransactionSystemException("commit failed");
    transaction.initCause(batch);

    PersistenceFailure failure = classifier.classify(transaction);

    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.DUPLICATE_EMAIL);
    assertThat(failure.constraintName()).isEqualTo("uq_accounts_email");
  }

  @Test
  void postgresWithoutConstraintKeepsSqlState() {
    PersistenceFailure failure = classifier.classify(postgres("23505", null));

    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.UNIQUE_VIOLATION);
    assertThat(failure.constraintName()).isNull();
  }

  @Test
  void cyclicCauseAndNextExceptionChainsTerminate() {
    SQLException first = new SQLException("first", "23505");
    SQLException second = new SQLException("second", "23503");
    first.initCause(second);
    second.initCause(first);
    first.setNextException(second);
    second.setNextException(first);

    PersistenceFailure failure = classifier.classify(first);

    assertThat(failure.sqlState()).isIn("23505", "23503");
    assertThat(failure.kind())
        .isIn(PersistenceFailure.Kind.UNIQUE_VIOLATION, PersistenceFailure.Kind.FOREIGN_KEY);
  }

  @Test
  void sqlExceptionWithoutSqlStateStaysUnknown() {
    PersistenceFailure failure = classifier.classify(new SQLException("no state"));

    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.UNKNOWN);
    assertThat(failure.sqlState()).isNull();
  }

  @Test
  void preciseSqlStateBeatsGenericTransactionAndResourceWrappers() {
    PSQLException unique = postgres("23505", "uq_accounts_email");
    CannotCreateTransactionException transaction =
        new CannotCreateTransactionException("tx", unique);
    DataAccessResourceFailureException resource =
        new DataAccessResourceFailureException(
            "resource", postgres("23514", "ck_word_meanings_not_blank"));

    PersistenceFailure uniqueFailure = classifier.classify(transaction);
    PersistenceFailure checkFailure = classifier.classify(resource);

    assertThat(uniqueFailure.kind()).isEqualTo(PersistenceFailure.Kind.DUPLICATE_EMAIL);
    assertThat(uniqueFailure.sqlState()).isEqualTo("23505");
    assertThat(uniqueFailure.constraintName()).isEqualTo("uq_accounts_email");
    assertThat(checkFailure.kind()).isEqualTo(PersistenceFailure.Kind.CHECK_VIOLATION);
    assertThat(checkFailure.constraintName()).isEqualTo("ck_word_meanings_not_blank");
    assertThat(transaction.getCause()).isSameAs(unique);
  }

  @Test
  void connectionSqlStateAndGenuineConnectionWrappersStayConnectionFailures() {
    CannotCreateTransactionException connection =
        new CannotCreateTransactionException("tx", new SQLException("conn", "08006"));

    assertThat(classifier.classify(connection).kind())
        .isEqualTo(PersistenceFailure.Kind.CONNECTION);
    assertThat(classifier.classify(new SQLException("conn", "08001")).kind())
        .isEqualTo(PersistenceFailure.Kind.CONNECTION);
    assertThat(classifier.classify(new CannotCreateTransactionException("tx")).kind())
        .isEqualTo(PersistenceFailure.Kind.CONNECTION);
  }

  @Test
  void unknownStructuredMetadataIsNotReclassifiedAsConnection() {
    CannotCreateTransactionException wrapped =
        new CannotCreateTransactionException("tx", new SQLException("mystery", "99999"));

    PersistenceFailure failure = classifier.classify(wrapped);

    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.UNKNOWN);
    assertThat(failure.sqlState()).isEqualTo("99999");
  }

  @Test
  void conflictingNestedMetadataPrefersPostgresConstraint() {
    SQLException generic = new SQLException("conn", "08006");
    generic.setNextException(postgres("23505", "uq_accounts_email"));
    CannotCreateTransactionException wrapped = new CannotCreateTransactionException("tx", generic);

    PersistenceFailure failure = classifier.classify(wrapped);

    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.DUPLICATE_EMAIL);
    assertThat(failure.constraintName()).isEqualTo("uq_accounts_email");
  }

  @Test
  void laterSqlStateIsUsedWhenTheFirstSqlExceptionHasNone() {
    SQLException first = new SQLException("no state");
    first.setNextException(new SQLException("unique", "23505"));

    PersistenceFailure failure = classifier.classify(first);

    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.UNIQUE_VIOLATION);
    assertThat(failure.sqlState()).isEqualTo("23505");
  }

  private static PSQLException postgres(String sqlState, String constraint) {
    StringBuilder payload = new StringBuilder();
    payload.append("SERROR\0C").append(sqlState).append("\0Mfailure\0");
    if (constraint != null) {
      payload.append('n').append(constraint).append('\0');
    }
    payload.append('\0');
    return new PSQLException(new ServerErrorMessage(payload.toString()));
  }
}
