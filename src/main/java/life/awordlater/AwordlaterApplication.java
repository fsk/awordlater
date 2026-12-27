package life.awordlater;

import life.awordlater.shared.configuration.properties.PlanProperties;
import life.awordlater.shared.configuration.properties.SecurityProperties;
import life.awordlater.shared.configuration.properties.SessionProperties;
import life.awordlater.shared.configuration.properties.UsageProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableConfigurationProperties({
  SessionProperties.class,
  UsageProperties.class,
  PlanProperties.class,
  SecurityProperties.class
})
public class AwordlaterApplication {

  public static void main(String[] args) {
    SpringApplication.run(AwordlaterApplication.class, args);
  }
}
