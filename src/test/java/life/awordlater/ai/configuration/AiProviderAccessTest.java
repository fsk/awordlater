package life.awordlater.ai.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class AiProviderAccessTest {

  @Test
  void mockProvidersRequireExclusiveLocalOrTestProfile() {
    AiProperties properties = properties("mock", "mock", 1);
    MockEnvironment test = new MockEnvironment();
    test.setActiveProfiles("test");
    assertThat(new AiProviderAccess(properties, test).mockGeneratorAllowed()).isTrue();
    assertThat(new AiProviderAccess(properties, test).mockValidatorAllowed()).isTrue();
    assertThat(new AiProviderAccess(properties, test).mockContentServable()).isTrue();

    MockEnvironment local = new MockEnvironment();
    local.setActiveProfiles("local");
    new AiProviderAccess(properties, local).validateStartup();
    assertThat(new AiProviderAccess(properties, local).permittedEnvironment()).isTrue();

    MockEnvironment prod = new MockEnvironment();
    prod.setActiveProfiles("prod");
    AiProviderAccess access = new AiProviderAccess(properties, prod);
    assertThat(access.mockGeneratorAllowed()).isFalse();
    assertThat(access.mockValidatorAllowed()).isFalse();
    assertThat(access.mockContentServable()).isFalse();
    assertThatThrownBy(access::validateStartup)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("mock AI providers");
  }

  @Test
  void mixedProfilesAndExcessiveCorrectionAttemptsAreRejected() {
    MockEnvironment mixed = new MockEnvironment();
    mixed.setActiveProfiles("test", "local");
    AiProviderAccess mixedAccess =
        new AiProviderAccess(properties("mock", "unavailable", 1), mixed);
    assertThat(mixedAccess.permittedEnvironment()).isFalse();
    assertThatThrownBy(mixedAccess::validateStartup).isInstanceOf(IllegalStateException.class);

    MockEnvironment none = new MockEnvironment();
    assertThat(
            new AiProviderAccess(properties("unavailable", "mock", 1), none).mockValidatorAllowed())
        .isFalse();

    MockEnvironment test = new MockEnvironment();
    test.setActiveProfiles("test");
    assertThatThrownBy(
            () ->
                new AiProviderAccess(properties("unavailable", "unavailable", 2), test)
                    .validateStartup())
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("correction");
  }

  @Test
  void unavailableProvidersAreAllowedOutsideLocalAndTest() {
    MockEnvironment prod = new MockEnvironment();
    prod.setActiveProfiles("prod");
    AiProviderAccess access =
        new AiProviderAccess(properties("unavailable", "unavailable", 1), prod);
    access.validateStartup();
    assertThat(access.mockGeneratorAllowed()).isFalse();
  }

  private static AiProperties properties(String generator, String validator, int corrections) {
    return new AiProperties(
        true,
        generator,
        validator,
        Duration.ofSeconds(8),
        corrections,
        100,
        Duration.ofMinutes(30),
        Duration.ofSeconds(40),
        Duration.ofSeconds(45),
        Duration.ofSeconds(8),
        Duration.ofMillis(40),
        20,
        4,
        8);
  }
}
