package life.awordlater.performance;

import java.util.ArrayList;
import java.util.List;
import life.awordlater.AwordlaterApplication;
import life.awordlater.FixedClockConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;

final class IsolatedBenchmarkSupport {

  private IsolatedBenchmarkSupport() {}

  static ConfigurableApplicationContext start(
      PostgreSQLContainer<?> postgres, String... extraProperties) {
    List<String> arguments = new ArrayList<>();
    arguments.add("--spring.datasource.url=" + postgres.getJdbcUrl());
    arguments.add("--spring.datasource.username=" + postgres.getUsername());
    arguments.add("--spring.datasource.password=" + postgres.getPassword());
    arguments.add("--spring.jpa.properties.hibernate.generate_statistics=true");
    arguments.add("--spring.main.banner-mode=off");
    arguments.add("--server.port=0");
    for (String extra : extraProperties) {
      arguments.add("--" + extra);
    }
    return new SpringApplicationBuilder(
            AwordlaterApplication.class,
            FixedClockConfiguration.class,
            SqlCaptureConfiguration.class)
        .run(arguments.toArray(String[]::new));
  }
}
