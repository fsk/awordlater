package life.awordlater;

import life.awordlater.ai.configuration.AiProperties;
import life.awordlater.shared.configuration.properties.PlanProperties;
import life.awordlater.shared.configuration.properties.SecurityProperties;
import life.awordlater.shared.configuration.properties.SessionProperties;
import life.awordlater.subscription.config.MembershipProperties;
import life.awordlater.subscription.config.PaymentProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
@EnableConfigurationProperties({
  SessionProperties.class,
  PlanProperties.class,
  SecurityProperties.class,
  MembershipProperties.class,
  PaymentProperties.class,
  AiProperties.class
})
public class AwordlaterApplication {

  public static void main(String[] args) {
    SpringApplication.run(AwordlaterApplication.class, args);
  }
}
