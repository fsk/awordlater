package life.awordlater.word.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import org.junit.jupiter.api.Test;

class LanguageTagPolicyTest {

  @Test
  void canonicalizesStandardAndRegionalTags() {
    assertThat(LanguageTagPolicy.canonicalize("en")).isEqualTo("en");
    assertThat(LanguageTagPolicy.canonicalize("EN")).isEqualTo("en");
    assertThat(LanguageTagPolicy.canonicalize("pt-BR")).isEqualTo("pt-BR");
    assertThat(LanguageTagPolicy.canonicalize("pt-br")).isEqualTo("pt-BR");
    assertThat(LanguageTagPolicy.canonicalize("zh-Hans")).isEqualTo("zh-Hans");
    assertThat(LanguageTagPolicy.canonicalize("zh-hans")).isEqualTo("zh-Hans");
  }

  @Test
  void rejectsMalformedEmptyUndAndPrivateUseOnlyTags() {
    assertInvalid(null);
    assertInvalid(" ");
    assertInvalid("not a tag");
    assertInvalid("und");
    assertInvalid("x-private");
    assertInvalid("x");
    assertThat(LanguageTagPolicy.canonicalize("en-x-private")).isEqualTo("en-x-private");
    assertInvalid("en-" + "a".repeat(40));
    assertInvalid("a".repeat(36));
  }

  private static void assertInvalid(String raw) {
    assertThatThrownBy(() -> LanguageTagPolicy.canonicalize(raw))
        .isInstanceOf(BusinessException.class)
        .extracting(exception -> ((BusinessException) exception).errorCode())
        .isEqualTo(ErrorCode.VALIDATION_ERROR);
  }
}
