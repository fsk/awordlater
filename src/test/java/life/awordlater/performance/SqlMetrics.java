package life.awordlater.performance;

import java.util.LinkedHashMap;
import java.util.Map;
import life.awordlater.usage.SqlStatementCapture;

final class SqlMetrics {

  private SqlMetrics() {}

  static Map<String, Object> capture(SqlStatementCapture sql) {
    Map<String, Object> metrics = new LinkedHashMap<>();
    metrics.put("preparedStatements", sql.preparedStatements());
    metrics.put("preparedStatementSql", sql.statements().size());
    metrics.put("executeCalls", sql.executeCalls());
    metrics.put("executeQueryCalls", sql.executeQueryCalls());
    metrics.put("executeUpdateCalls", sql.executeUpdateCalls());
    metrics.put("individualExecutions", sql.executions());
    metrics.put("executeBatchCalls", sql.executeBatchCalls());
    metrics.put("executeLargeBatchCalls", sql.executeLargeBatchCalls());
    metrics.put("batchExecutions", sql.batchExecutions());
    metrics.put("batchedStatements", sql.batchedStatements());
    metrics.put("failedExecutions", sql.failedExecutions());
    metrics.put("logicalInserts", sql.logicalInserts());
    metrics.put("logicalUpdates", sql.logicalUpdates());
    metrics.put("logicalDeletes", sql.logicalDeletes());
    metrics.put("unknownBatchCounts", sql.unknownBatchCounts());
    metrics.put("accountWriteLocks", sql.accountWriteLockCount());
    metrics.put("connectionAcquisitions", sql.connectionAcquisitions());
    metrics.put("connectionTimeouts", sql.connectionTimeouts());
    metrics.put("averageConnectionAcquisitionMs", sql.averageConnectionAcquisitionMs());
    metrics.put("roundTripDisclaimer", "JDBC invocation counts are not network round-trip counts.");
    return metrics;
  }
}
