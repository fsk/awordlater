package life.awordlater.ai.configuration;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class AiStartupValidator implements ApplicationRunner {

  private final AiProviderAccess access;

  public AiStartupValidator(AiProviderAccess access) {
    this.access = access;
  }

  @Override
  public void run(ApplicationArguments args) {
    access.validateStartup();
  }
}
