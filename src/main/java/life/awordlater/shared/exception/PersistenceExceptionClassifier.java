package life.awordlater.shared.exception;

import java.sql.SQLException;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

@Component
public class PersistenceExceptionClassifier {

  public PersistenceFailure classify(Throwable throwable) {
    SQLException sqlException = findSqlException(throwable);
    String sqlState = sqlException == null ? null : sqlException.getSQLState();
    String constraint = constraintName(sqlException);
    String exceptionType = throwable == null ? "unknown" : throwable.getClass().getSimpleName();
    if (isConnectionFailure(throwable, sqlState)) {
      return new PersistenceFailure(
          PersistenceFailure.Kind.CONNECTION, sqlState, constraint, exceptionType);
    }
    if (sqlState == null) {
      return new PersistenceFailure(
          PersistenceFailure.Kind.UNKNOWN, null, constraint, exceptionType);
    }
    return new PersistenceFailure(kind(sqlState, constraint), sqlState, constraint, exceptionType);
  }

  public boolean duplicateEmail(Throwable throwable) {
    return classify(throwable).kind() == PersistenceFailure.Kind.DUPLICATE_EMAIL;
  }

  private static PersistenceFailure.Kind kind(String sqlState, String constraint) {
    if (sqlState.startsWith("08")) {
      return PersistenceFailure.Kind.CONNECTION;
    }
    return switch (sqlState) {
      case "23505" -> uniqueKind(constraint);
      case "23503" -> PersistenceFailure.Kind.FOREIGN_KEY;
      case "23502" -> PersistenceFailure.Kind.NOT_NULL;
      case "23514" -> PersistenceFailure.Kind.CHECK_VIOLATION;
      case "40001" -> PersistenceFailure.Kind.SERIALIZATION;
      case "40P01" -> PersistenceFailure.Kind.DEADLOCK;
      case "55P03" -> PersistenceFailure.Kind.LOCK_NOT_AVAILABLE;
      default -> PersistenceFailure.Kind.UNKNOWN;
    };
  }

  private static PersistenceFailure.Kind uniqueKind(String constraint) {
    if ("uq_accounts_email".equals(constraint)) {
      return PersistenceFailure.Kind.DUPLICATE_EMAIL;
    }
    if ("uq_plans_owner_client_plan".equals(constraint)) {
      return PersistenceFailure.Kind.PLAN_IDEMPOTENCY;
    }
    return PersistenceFailure.Kind.UNIQUE_VIOLATION;
  }

  private static boolean isConnectionFailure(Throwable throwable, String sqlState) {
    if (sqlState != null && sqlState.startsWith("08")) {
      return true;
    }
    Throwable current = throwable;
    while (current != null) {
      if (current instanceof CannotGetJdbcConnectionException
          || current instanceof DataAccessResourceFailureException
          || current instanceof CannotCreateTransactionException) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }

  private static SQLException findSqlException(Throwable throwable) {
    Throwable current = throwable;
    while (current != null) {
      if (current instanceof SQLException sqlException) {
        return sqlException;
      }
      current = current.getCause();
    }
    return null;
  }

  private static String constraintName(SQLException sqlException) {
    SQLException current = sqlException;
    while (current != null) {
      if (current instanceof PSQLException postgres) {
        ServerErrorMessage message = postgres.getServerErrorMessage();
        if (message != null && message.getConstraint() != null) {
          return message.getConstraint();
        }
      }
      current = current.getNextException();
    }
    return null;
  }
}
