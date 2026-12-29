package life.awordlater.shared.logging;

import ch.qos.logback.classic.LoggerContext;
import jakarta.annotation.PostConstruct;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;

@Configuration
public class LoggingPrivacyConfiguration {

  @PostConstruct
  void installRejectedValueFilter() {
    if (!(LoggerFactory.getILoggerFactory() instanceof LoggerContext context)) {
      return;
    }
    boolean alreadyInstalled =
        context.getTurboFilterList().stream().anyMatch(RejectedValueLogFilter.class::isInstance);
    if (alreadyInstalled) {
      return;
    }
    RejectedValueLogFilter filter = new RejectedValueLogFilter();
    filter.setContext(context);
    filter.start();
    context.addTurboFilter(filter);
  }
}
