package life.awordlater.shared.exception;

import java.sql.BatchUpdateException;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.CannotCreateTransactionException;

@Component
public class PersistenceExceptionClassifier {

  public PersistenceFailure classify(Throwable throwable) {
    String exceptionType = throwable == null ? "unknown" : throwable.getClass().getSimpleName();
    List<SQLException> sqlExceptions = collectSqlExceptions(throwable);
    SQLException chosen = choose(sqlExceptions);
    String sqlState = chosen == null ? null : chosen.getSQLState();
    String constraint = constraintName(chosen);
    if (sqlState != null && !sqlState.isBlank()) {
      return new PersistenceFailure(
          kind(sqlState, constraint), sqlState, constraint, exceptionType);
    }
    if (hasConnectionWrapper(throwable)) {
      return new PersistenceFailure(
          PersistenceFailure.Kind.CONNECTION, sqlState, constraint, exceptionType);
    }
    return new PersistenceFailure(
        PersistenceFailure.Kind.UNKNOWN, sqlState, constraint, exceptionType);
  }

  public boolean duplicateEmail(Throwable throwable) {
    return classify(throwable).kind() == PersistenceFailure.Kind.DUPLICATE_EMAIL;
  }

  public boolean duplicateWord(Throwable throwable) {
    return "uq_words_owner_normalized_pair".equals(classify(throwable).constraintName());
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

  private static boolean hasConnectionWrapper(Throwable throwable) {
    for (Throwable current : walk(throwable)) {
      if (current instanceof CannotGetJdbcConnectionException
          || current instanceof DataAccessResourceFailureException
          || current instanceof CannotCreateTransactionException) {
        return true;
      }
    }
    return false;
  }

  private static SQLException choose(List<SQLException> sqlExceptions) {
    SQLException postgresWithConstraint = null;
    SQLException postgresWithState = null;
    SQLException withState = null;
    for (SQLException sqlException : sqlExceptions) {
      String sqlState = sqlException.getSQLState();
      String constraint = constraintName(sqlException);
      if (sqlException instanceof PSQLException && sqlState != null && constraint != null) {
        postgresWithConstraint = sqlException;
        break;
      }
      if (postgresWithState == null && sqlException instanceof PSQLException && sqlState != null) {
        postgresWithState = sqlException;
      }
      if (withState == null && sqlState != null) {
        withState = sqlException;
      }
    }
    if (postgresWithConstraint != null) {
      return postgresWithConstraint;
    }
    if (postgresWithState != null) {
      return postgresWithState;
    }
    if (withState != null) {
      return withState;
    }
    return sqlExceptions.isEmpty() ? null : sqlExceptions.getFirst();
  }

  private static List<SQLException> collectSqlExceptions(Throwable throwable) {
    List<SQLException> sqlExceptions = new ArrayList<>();
    for (Throwable current : walk(throwable)) {
      if (current instanceof SQLException sqlException) {
        sqlExceptions.add(sqlException);
      }
    }
    return sqlExceptions;
  }

  private static List<Throwable> walk(Throwable throwable) {
    List<Throwable> ordered = new ArrayList<>();
    if (throwable == null) {
      return ordered;
    }
    ArrayDeque<Throwable> pending = new ArrayDeque<>();
    Map<Throwable, Boolean> visited = new IdentityHashMap<>();
    pending.add(throwable);
    while (!pending.isEmpty()) {
      Throwable current = pending.removeFirst();
      if (current == null || visited.put(current, Boolean.TRUE) != null) {
        continue;
      }
      ordered.add(current);
      if (current.getCause() != null) {
        pending.addLast(current.getCause());
      }
      if (current instanceof SQLException sqlException) {
        SQLException next = sqlException.getNextException();
        if (next != null) {
          pending.addLast(next);
        }
      }
      if (current instanceof BatchUpdateException batch && batch.getNextException() != null) {
        pending.addLast(batch.getNextException());
      }
    }
    return ordered;
  }

  private static String constraintName(SQLException sqlException) {
    if (sqlException instanceof PSQLException postgres) {
      ServerErrorMessage message = postgres.getServerErrorMessage();
      if (message != null && message.getConstraint() != null) {
        return message.getConstraint();
      }
    }
    return null;
  }
}
