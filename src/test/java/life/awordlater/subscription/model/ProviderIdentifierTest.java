package life.awordlater.subscription.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ProviderIdentifierTest {

  @Test
  void preservesExactValidIdentifiersIncludingCase() {
    assertThat(ProviderIdentifier.require("Evt-ABC", "id")).isEqualTo("Evt-ABC");
    assertThat(ProviderIdentifier.optional("Evt-ABC", "id")).isEqualTo("Evt-ABC");
    assertThat(ProviderIdentifier.optional(null, "id")).isNull();
    assertThat(ProviderIdentifier.require("a".repeat(128), "id")).hasSize(128);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " ", "\t", "\n", " lead", "trail ", "\tlead", "trail\n"})
  void rejectsBlankAndPaddedIdentifiers(String value) {
    assertThatThrownBy(() -> ProviderIdentifier.require(value, "id"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> ProviderIdentifier.optional(value, "id"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void rejectsNullMandatoryAndExcessiveLength() {
    assertThatThrownBy(() -> ProviderIdentifier.require(null, "id"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> ProviderIdentifier.require("a".repeat(129), "id"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
