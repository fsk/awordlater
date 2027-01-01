package life.awordlater.ai.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ContentOriginTest {

  @Test
  void mockProviderIsNeverClassifiedAsGeneratedOrVerified() {
    assertThat(ContentOrigin.fromProvider("MOCK")).isEqualTo(ContentOrigin.MOCK);
    assertThat(ContentOrigin.fromProvider("mock")).isEqualTo(ContentOrigin.MOCK);
    assertThat(ContentOrigin.fromProvider("OPENAI")).isEqualTo(ContentOrigin.AI_GENERATED);
    assertThat(ContentOrigin.fromProvider(null)).isEqualTo(ContentOrigin.AI_GENERATED);
    assertThat(ContentOrigin.MOCK.mock()).isTrue();
    assertThat(ContentOrigin.AI_GENERATED.mock()).isFalse();
  }
}
