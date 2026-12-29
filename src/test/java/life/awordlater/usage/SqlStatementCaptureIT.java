package life.awordlater.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class SqlStatementCaptureIT {

  @Container
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Test
  void capturesPrepareExecuteBatchClearAndLogicalRows() throws Exception {
    SqlStatementCapture capture = capture();
    try (Connection connection = capture.getConnection();
        Statement setup = connection.createStatement()) {
      setup.execute("create temporary table capture_items(id int primary key, label text)");
      capture.clear();
      try (PreparedStatement insert =
          connection.prepareStatement("insert into capture_items(id, label) values (?, ?)")) {
        insert.setInt(1, 1);
        insert.setString(2, "a");
        insert.addBatch();
        insert.setInt(1, 2);
        insert.setString(2, "b");
        insert.addBatch();
        int[] counts = insert.executeBatch();
        assertThat(counts).hasSize(2);
        insert.clearBatch();
        insert.setInt(1, 3);
        insert.setString(2, "c");
        insert.addBatch();
        insert.executeBatch();
      }
      try (PreparedStatement update =
          connection.prepareStatement("update capture_items set label = ? where id = ?")) {
        update.setString(1, "z");
        update.setInt(2, 1);
        assertThat(update.executeUpdate()).isEqualTo(1);
      }
      try (PreparedStatement query =
          connection.prepareStatement("select count(*) from capture_items")) {
        query.executeQuery().close();
      }
    }

    assertThat(capture.preparedStatements()).isGreaterThanOrEqualTo(3);
    assertThat(capture.executeBatchCalls()).isEqualTo(2);
    assertThat(capture.batchedStatements()).isEqualTo(3);
    assertThat(capture.executeUpdateCalls()).isEqualTo(1);
    assertThat(capture.executeQueryCalls()).isEqualTo(1);
    assertThat(capture.logicalInserts()).isEqualTo(3);
    assertThat(capture.logicalUpdates()).isEqualTo(1);
    assertThat(capture.failedExecutions()).isZero();
  }

  @Test
  void failedBatchExecutionIsRecordedAndDoesNotCountAsSuccess() throws Exception {
    SqlStatementCapture capture = capture();
    try (Connection connection = capture.getConnection();
        Statement setup = connection.createStatement()) {
      setup.execute("create temporary table capture_fail(id int primary key)");
      capture.clear();
      try (PreparedStatement insert =
          connection.prepareStatement("insert into capture_fail(id) values (?)")) {
        insert.setInt(1, 1);
        insert.addBatch();
        insert.setInt(1, 1);
        insert.addBatch();
        assertThatThrownBy(insert::executeBatch).isInstanceOf(SQLException.class);
      }
    }

    assertThat(capture.failedExecutions()).isEqualTo(1);
    assertThat(capture.executeBatchCalls()).isZero();
    assertThat(capture.logicalInserts()).isZero();
  }

  private static SqlStatementCapture capture() {
    DriverManagerDataSource dataSource = new DriverManagerDataSource();
    dataSource.setUrl(POSTGRES.getJdbcUrl());
    dataSource.setUsername(POSTGRES.getUsername());
    dataSource.setPassword(POSTGRES.getPassword());
    return new SqlStatementCapture(dataSource);
  }
}
