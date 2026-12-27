package life.awordlater.usage;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.sql.DataSource;
import org.springframework.jdbc.datasource.DelegatingDataSource;

public final class SqlStatementCapture extends DelegatingDataSource {

  private final List<String> statements = new ArrayList<>();

  public SqlStatementCapture(DataSource target) {
    super(target);
  }

  public synchronized void clear() {
    statements.clear();
  }

  public synchronized List<String> statements() {
    return List.copyOf(statements);
  }

  public synchronized long accountLockCount() {
    return statements.stream().filter(SqlStatementCapture::isAccountLock).count();
  }

  public synchronized List<String> accountLockStatements() {
    return statements.stream().filter(SqlStatementCapture::isAccountLock).toList();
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

  static boolean isAccountLock(String sql) {
    String normalized = sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    return normalized.contains(" from accounts ")
        && (normalized.contains(" for update")
            || normalized.contains(" for no key update")
            || normalized.contains(" for share")
            || normalized.contains(" for key share"));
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
        return method.invoke(target, args);
      } catch (InvocationTargetException exception) {
        throw exception.getCause();
      }
    }
  }
}
