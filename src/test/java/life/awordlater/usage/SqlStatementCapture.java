package life.awordlater.usage;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;

public final class SqlStatementCapture extends DelegatingDataSource {

  private final List<String> statements = new ArrayList<>();
  private int executions;
  private int batchExecutions;
  private int batchedStatements;

  public SqlStatementCapture(DataSource target) {
    super(target);
  }

  public synchronized void clear() {
    statements.clear();
    executions = 0;
    batchExecutions = 0;
    batchedStatements = 0;
  }

  public synchronized List<String> statements() {
    return List.copyOf(statements);
  }

  public synchronized int executions() {
    return executions;
  }

  public synchronized int batchExecutions() {
    return batchExecutions;
  }

  public synchronized int batchedStatements() {
    return batchedStatements;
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
    return wrap(super.getConnection());
  }

  @Override
  public Connection getConnection(String username, String password) throws SQLException {
    return wrap(super.getConnection(username, password));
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
    }
  }

  private synchronized void recordExecution() {
    executions++;
  }

  private synchronized void recordBatch(int size) {
    batchExecutions++;
    batchedStatements += size;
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

  private final class ConnectionHandler implements InvocationHandler {

    private final Connection target;

    private ConnectionHandler(Connection target) {
      this.target = target;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
      if ("prepareStatement".equals(method.getName())
          && args != null
          && args[0] instanceof String sql) {
        record(sql);
      }
      if ("prepareCall".equals(method.getName()) && args != null && args[0] instanceof String sql) {
        record(sql);
      }
      try {
        Object result = method.invoke(target, args);
        if (result instanceof PreparedStatement preparedStatement) {
          return wrapStatement(preparedStatement);
        }
        return result;
      } catch (InvocationTargetException exception) {
        throw exception.getCause();
      }
    }
  }

  private PreparedStatement wrapStatement(PreparedStatement statement) {
    return (PreparedStatement)
        Proxy.newProxyInstance(
            PreparedStatement.class.getClassLoader(),
            new Class<?>[] {PreparedStatement.class},
            new StatementHandler(statement));
  }

  private final class StatementHandler implements InvocationHandler {

    private final PreparedStatement target;
    private int pendingBatch;

    private StatementHandler(PreparedStatement target) {
      this.target = target;
    }

    @Override
    public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
      String name = method.getName();
      if ("addBatch".equals(name)) {
        pendingBatch++;
      }
      try {
        Object result = method.invoke(target, args);
        if ("execute".equals(name) || "executeUpdate".equals(name) || "executeQuery".equals(name)) {
          recordExecution();
        }
        if ("executeBatch".equals(name) || "executeLargeBatch".equals(name)) {
          recordBatch(pendingBatch);
          pendingBatch = 0;
        }
        return result;
      } catch (InvocationTargetException exception) {
        throw exception.getCause();
      }
    }
  }
}
