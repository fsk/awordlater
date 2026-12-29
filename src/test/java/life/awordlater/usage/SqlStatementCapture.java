package life.awordlater.usage;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;

public final class SqlStatementCapture extends DelegatingDataSource {

  private final List<String> statements = new ArrayList<>();
  private int preparedStatements;
  private int executeCalls;
  private int executeQueryCalls;
  private int executeUpdateCalls;
  private int executeBatchCalls;
  private int executeLargeBatchCalls;
  private int batchedStatements;
  private int failedExecutions;
  private int logicalInserts;
  private int logicalUpdates;
  private int logicalDeletes;
  private int unknownBatchCounts;
  private int connectionAcquisitions;
  private int connectionTimeouts;
  private long connectionAcquisitionNanos;

  public SqlStatementCapture(DataSource target) {
    super(target);
  }

  public synchronized void clear() {
    statements.clear();
    preparedStatements = 0;
    executeCalls = 0;
    executeQueryCalls = 0;
    executeUpdateCalls = 0;
    executeBatchCalls = 0;
    executeLargeBatchCalls = 0;
    batchedStatements = 0;
    failedExecutions = 0;
    logicalInserts = 0;
    logicalUpdates = 0;
    logicalDeletes = 0;
    unknownBatchCounts = 0;
    connectionAcquisitions = 0;
    connectionTimeouts = 0;
    connectionAcquisitionNanos = 0;
  }

  public synchronized List<String> statements() {
    return List.copyOf(statements);
  }

  public synchronized int preparedStatements() {
    return preparedStatements;
  }

  public synchronized int executions() {
    return executeCalls + executeQueryCalls + executeUpdateCalls;
  }

  public synchronized int executeCalls() {
    return executeCalls;
  }

  public synchronized int executeQueryCalls() {
    return executeQueryCalls;
  }

  public synchronized int executeUpdateCalls() {
    return executeUpdateCalls;
  }

  public synchronized int batchExecutions() {
    return executeBatchCalls + executeLargeBatchCalls;
  }

  public synchronized int executeBatchCalls() {
    return executeBatchCalls;
  }

  public synchronized int executeLargeBatchCalls() {
    return executeLargeBatchCalls;
  }

  public synchronized int batchedStatements() {
    return batchedStatements;
  }

  public synchronized int failedExecutions() {
    return failedExecutions;
  }

  public synchronized int logicalInserts() {
    return logicalInserts;
  }

  public synchronized int logicalUpdates() {
    return logicalUpdates;
  }

  public synchronized int logicalDeletes() {
    return logicalDeletes;
  }

  public synchronized int unknownBatchCounts() {
    return unknownBatchCounts;
  }

  public synchronized int connectionAcquisitions() {
    return connectionAcquisitions;
  }

  public synchronized int connectionTimeouts() {
    return connectionTimeouts;
  }

  public synchronized Double averageConnectionAcquisitionMs() {
    if (connectionAcquisitions == 0) {
      return null;
    }
    return (connectionAcquisitionNanos / (double) connectionAcquisitions) / 1_000_000.0;
  }

  public synchronized long accountSelectCount() {
    return statements.stream().filter(SqlStatementCapture::isAccountSelect).count();
  }

  public synchronized long accountWriteLockCount() {
    return statements.stream().filter(SqlStatementCapture::isAccountWriteLock).count();
  }

  public synchronized long accountReadLockCount() {
    return statements.stream().filter(SqlStatementCapture::isAccountReadLock).count();
  }

  public synchronized List<String> accountWriteLockStatements() {
    return statements.stream().filter(SqlStatementCapture::isAccountWriteLock).toList();
  }

  @Override
  public Connection getConnection() throws SQLException {
    return wrap(acquire(() -> super.getConnection()));
  }

  @Override
  public Connection getConnection(String username, String password) throws SQLException {
    return wrap(acquire(() -> super.getConnection(username, password)));
  }

  private Connection acquire(SqlSupplier<Connection> supplier) throws SQLException {
    long started = System.nanoTime();
    try {
      Connection connection = supplier.get();
      recordAcquisition(System.nanoTime() - started, false);
      return connection;
    } catch (SQLException exception) {
      recordAcquisition(System.nanoTime() - started, isTimeout(exception));
      throw exception;
    }
  }

  private Connection wrap(Connection connection) {
    return (Connection)
        Proxy.newProxyInstance(
            Connection.class.getClassLoader(),
            new Class<?>[] {Connection.class},
            new ConnectionHandler(connection));
  }

  private synchronized void record(String sql) {
    if (sql != null && !sql.isBlank()) {
      statements.add(sql);
      preparedStatements++;
    }
  }

  private synchronized void recordAcquisition(long nanos, boolean timeout) {
    connectionAcquisitions++;
    connectionAcquisitionNanos += nanos;
    if (timeout) {
      connectionTimeouts++;
    }
  }

  private synchronized void recordSuccess(String method, String sql, Object result) {
    switch (method) {
      case "execute" -> executeCalls++;
      case "executeQuery" -> executeQueryCalls++;
      case "executeUpdate", "executeLargeUpdate" -> {
        executeUpdateCalls++;
        if (result instanceof Number number) {
          recordLogical(sql, number.longValue());
        }
      }
      default -> {
        // Other JDBC methods are not execution counters.
      }
    }
  }

  private synchronized void recordBatch(String method, String sql, int pending, Object result) {
    if ("executeLargeBatch".equals(method)) {
      executeLargeBatchCalls++;
    } else {
      executeBatchCalls++;
    }
    batchedStatements += pending;
    if (result instanceof int[] counts) {
      for (int count : counts) {
        recordBatchCount(sql, count);
      }
    } else if (result instanceof long[] counts) {
      for (long count : counts) {
        recordBatchCount(sql, count);
      }
    }
  }

  private synchronized void recordFailure() {
    failedExecutions++;
  }

  private void recordBatchCount(String sql, long count) {
    if (count == Statement.SUCCESS_NO_INFO || count == Statement.EXECUTE_FAILED) {
      unknownBatchCounts++;
      return;
    }
    if (count >= 0) {
      recordLogical(sql, count);
    }
  }

  private void recordLogical(String sql, long count) {
    if (count <= 0 || sql == null) {
      return;
    }
    String normalized = normalize(sql);
    if (normalized.startsWith("insert ")) {
      logicalInserts += count;
    } else if (normalized.startsWith("update ")) {
      logicalUpdates += count;
    } else if (normalized.startsWith("delete ")) {
      logicalDeletes += count;
    }
  }

  public static String normalize(String sql) {
    return sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
  }

  static boolean isAccountSelect(String sql) {
    String normalized = normalize(sql);
    return normalized.startsWith("select ") && referencesAccounts(normalized);
  }

  static boolean isAccountWriteLock(String sql) {
    String normalized = normalize(sql);
    return isAccountSelect(sql)
        && (normalized.contains(" for no key update") || normalized.contains(" for update"));
  }

  static boolean isAccountReadLock(String sql) {
    String normalized = normalize(sql);
    return isAccountSelect(sql)
        && (normalized.contains(" for key share") || normalized.contains(" for share"));
  }

  private static boolean referencesAccounts(String normalized) {
    return normalized.contains(" from accounts ")
        || normalized.contains(" from accounts,")
        || normalized.endsWith(" from accounts");
  }

  private static boolean isTimeout(SQLException exception) {
    String message = exception.getMessage();
    return message != null && message.toLowerCase(Locale.ROOT).contains("timeout");
  }

  private static boolean isExecution(String name) {
    return "execute".equals(name)
        || "executeQuery".equals(name)
        || "executeUpdate".equals(name)
        || "executeLargeUpdate".equals(name)
        || "executeBatch".equals(name)
        || "executeLargeBatch".equals(name);
  }

  @FunctionalInterface
  private interface SqlSupplier<T> {
    T get() throws SQLException;
  }

  private final class ConnectionHandler implements InvocationHandler {

    private final Connection target;

    private ConnectionHandler(Connection target) {
      this.target = target;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
      if (("prepareStatement".equals(method.getName()) || "prepareCall".equals(method.getName()))
          && args != null
          && args[0] instanceof String sql) {
        record(sql);
      }
      try {
        Object result = method.invoke(target, args);
        if (result instanceof PreparedStatement preparedStatement) {
          String sql = args != null && args[0] instanceof String text ? text : null;
          return wrapPrepared(preparedStatement, sql);
        }
        if (result instanceof Statement statement) {
          return wrapStatement(statement);
        }
        return result;
      } catch (InvocationTargetException exception) {
        throw exception.getCause();
      }
    }
  }

  private PreparedStatement wrapPrepared(PreparedStatement statement, String sql) {
    return (PreparedStatement)
        Proxy.newProxyInstance(
            PreparedStatement.class.getClassLoader(),
            new Class<?>[] {PreparedStatement.class},
            new StatementHandler(statement, sql));
  }

  private Statement wrapStatement(Statement statement) {
    return (Statement)
        Proxy.newProxyInstance(
            Statement.class.getClassLoader(),
            new Class<?>[] {Statement.class},
            new StatementHandler(statement, null));
  }

  private final class StatementHandler implements InvocationHandler {

    private final Statement target;
    private String sql;
    private int pendingBatch;

    private StatementHandler(Statement target, String sql) {
      this.target = target;
      this.sql = sql;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
      String name = method.getName();
      if ("addBatch".equals(name)) {
        pendingBatch++;
        if (args != null && args.length > 0 && args[0] instanceof String text) {
          sql = text;
          record(text);
        }
      }
      if ("clearBatch".equals(name)) {
        pendingBatch = 0;
      }
      try {
        Object result = method.invoke(target, args);
        if (isExecution(name)) {
          if ("executeBatch".equals(name) || "executeLargeBatch".equals(name)) {
            recordBatch(name, sql, pendingBatch, result);
            pendingBatch = 0;
          } else {
            String executedSql =
                args != null && args.length > 0 && args[0] instanceof String text ? text : sql;
            recordSuccess(name, executedSql, result);
          }
        }
        return result;
      } catch (InvocationTargetException exception) {
        if (isExecution(name)) {
          recordFailure();
          if ("executeBatch".equals(name) || "executeLargeBatch".equals(name)) {
            pendingBatch = 0;
          }
        }
        throw exception.getCause();
      }
    }
  }
}
