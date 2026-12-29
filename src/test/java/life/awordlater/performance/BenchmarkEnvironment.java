package life.awordlater.performance;

import java.lang.management.ManagementFactory;
import java.util.LinkedHashMap;
import java.util.Map;
import org.testcontainers.containers.PostgreSQLContainer;

final class BenchmarkEnvironment {

  private BenchmarkEnvironment() {}

  static Map<String, Object> capture(PostgreSQLContainer<?> postgres) {
    Map<String, Object> env = new LinkedHashMap<>();
    env.put("os", System.getProperty("os.name") + " " + System.getProperty("os.version"));
    env.put("arch", System.getProperty("os.arch"));
    env.put("java", System.getProperty("java.version"));
    env.put("processors", Runtime.getRuntime().availableProcessors());
    env.put("maxHeapBytes", Runtime.getRuntime().maxMemory());
    env.put("jvmArgs", ManagementFactory.getRuntimeMXBean().getInputArguments());
    env.put("postgresImage", postgres.getDockerImageName());
    env.put("mode", BenchmarkIterations.fastMode() ? "fast" : "full");
    env.put("timestamp", java.time.Instant.now().toString());
    env.put(
        "capacityDisclaimer",
        "Local Testcontainers results describe this environment and are not production capacity claims.");
    return env;
  }
}
