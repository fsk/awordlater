package life.awordlater.ai.configuration;

import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import org.springframework.core.env.Environment;

public class AiProviderAccess {

  private static final Set<String> ALLOWED = Set.of("local", "test");
  private static final Set<String> FORBIDDEN = Set.of("prod", "production", "staging");

  private final AiProperties properties;
  private final Environment environment;

  public AiProviderAccess(AiProperties properties, Environment environment) {
    this.properties = properties;
    this.environment = environment;
  }

  public boolean mockGeneratorAllowed() {
    return "mock".equalsIgnoreCase(properties.generatorProvider()) && permittedEnvironment();
  }

  public boolean mockValidatorAllowed() {
    return "mock".equalsIgnoreCase(properties.validatorProvider()) && permittedEnvironment();
  }

  public boolean permittedEnvironment() {
    String[] active = environment.getActiveProfiles();
    if (active.length != 1) {
      return false;
    }
    String profile = active[0];
    return ALLOWED.contains(profile) && Arrays.stream(active).noneMatch(FORBIDDEN::contains);
  }

  public void validateStartup() {
    boolean mockRequested =
        "mock".equalsIgnoreCase(properties.generatorProvider())
            || "mock".equalsIgnoreCase(properties.validatorProvider());
    if (mockRequested && !permittedEnvironment()) {
      throw new IllegalStateException(
          "mock AI providers require an exclusive local or test profile");
    }
    if (properties.maxCorrectionAttempts() > 1) {
      throw new IllegalStateException("at most one correction cycle is approved");
    }
    int stages = 2 + (2 * properties.maxCorrectionAttempts());
    Duration minimumLease = properties.providerTimeout().multipliedBy(stages);
    if (properties.generationLease().compareTo(minimumLease) < 0) {
      throw new IllegalStateException(
          "generation lease must cover generator and validator timeouts");
    }
    if (properties.reservationExpiration().compareTo(properties.generationLease()) < 0) {
      throw new IllegalStateException("reservation expiration must cover the generation lease");
    }
  }

  public boolean mockContentServable() {
    return mockGeneratorAllowed();
  }
}
