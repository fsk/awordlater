package life.awordlater.shared.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;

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
  void walksNestedCausesWithoutUsingMessageText() {
    SQLException sql = new SQLException("duplicate key value violates unique constraint", "23505");
    RuntimeException nested = new RuntimeException("wrapper", sql);

    PersistenceFailure failure = classifier.classify(nested);

    assertThat(failure.kind()).isEqualTo(PersistenceFailure.Kind.UNIQUE_VIOLATION);
    assertThat(classifier.duplicateEmail(nested)).isFalse();
  }
}
