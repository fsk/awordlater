package life.awordlater.performance;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;

final class ExplainCollector {

  private final JdbcTemplate jdbc;
  private final ObjectMapper mapper;

  ExplainCollector(JdbcTemplate jdbc, ObjectMapper mapper) {
    this.jdbc = jdbc;
    this.mapper = mapper;
  }

  Map<String, Object> explain(String name, String sql, Object... args) {
    String json =
        jdbc.query(
            "explain (analyze, buffers, format json) " + sql,
            rs -> rs.next() ? rs.getString(1) : "[]",
            args);
    try {
      JsonNode root = mapper.readTree(json).get(0);
      JsonNode plan = root.get("Plan");
      Map<String, Object> summary = new LinkedHashMap<>();
      summary.put("name", name);
      summary.put("planningTimeMs", root.path("Planning Time").asDouble());
      summary.put("executionTimeMs", root.path("Execution Time").asDouble());
      summary.put("nodeType", plan.path("Node Type").asText());
      summary.put("actualRows", plan.path("Actual Rows").asDouble());
      summary.put("planRows", plan.path("Plan Rows").asDouble());
      summary.put("sharedHitBlocks", plan.path("Shared Hit Blocks").asInt());
      summary.put("sharedReadBlocks", plan.path("Shared Read Blocks").asInt());
      summary.put("rowsRemovedByFilter", plan.path("Rows Removed by Filter").asInt());
      summary.put("tempReadBlocks", plan.path("Temp Read Blocks").asInt());
      summary.put("tempWrittenBlocks", plan.path("Temp Written Blocks").asInt());
      summary.put("plan", mapper.readValue(json, Object.class));
      return summary;
    } catch (Exception exception) {
      throw new IllegalStateException("Unable to parse execution plan for " + name, exception);
    }
  }
}
