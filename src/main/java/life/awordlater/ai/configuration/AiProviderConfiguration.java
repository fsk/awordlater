package life.awordlater.ai.configuration;

import life.awordlater.ai.provider.AiDictionaryGenerator;
import life.awordlater.ai.provider.AiDictionaryValidator;
import life.awordlater.ai.provider.MockAiControl;
import life.awordlater.ai.provider.MockAiDictionaryGenerator;
import life.awordlater.ai.provider.MockAiDictionaryValidator;
import life.awordlater.ai.provider.UnavailableAiDictionaryGenerator;
import life.awordlater.ai.provider.UnavailableAiDictionaryValidator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration
@EnableConfigurationProperties(AiProperties.class)
public class AiProviderConfiguration {

  @Bean
  MockAiControl mockAiControl() {
    return new MockAiControl();
  }

  @Bean
  AiProviderAccess aiProviderAccess(AiProperties properties, Environment environment) {
    return new AiProviderAccess(properties, environment);
  }

  @Bean
  MonotonicClock monotonicClock() {
    return System::nanoTime;
  }

  @Bean
  io.micrometer.core.instrument.MeterRegistry meterRegistry() {
    return new io.micrometer.core.instrument.simple.SimpleMeterRegistry();
  }

  @Bean
  AiDictionaryGenerator aiDictionaryGenerator(AiProviderAccess access, MockAiControl control) {
    if (access.mockGeneratorAllowed()) {
      return new MockAiDictionaryGenerator(control);
    }
    return new UnavailableAiDictionaryGenerator();
  }

  @Bean
  AiDictionaryValidator aiDictionaryValidator(AiProviderAccess access, MockAiControl control) {
    if (access.mockValidatorAllowed()) {
      return new MockAiDictionaryValidator(control);
    }
    return new UnavailableAiDictionaryValidator();
  }
}
