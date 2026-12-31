package life.awordlater.word.entity;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountLanguagePairEntityTest {

  @Test
  void retainClearsSelectionAndMatchesTheChosenPair() {
    Instant now = Instant.parse("2026-01-15T12:00:00Z");
    AccountLanguagePairEntity pair =
        AccountLanguagePairEntity.selected(UUID.randomUUID(), "en", "tr", now);
    assertThat(pair.isSelectionLocked()).isTrue();
    assertThat(pair.getLockedAt()).isEqualTo(now);
    pair.requireSelection(now.plusSeconds(1));
    assertThat(pair.isSelectionRequired()).isTrue();

    pair.retain("de", "fr", now.plusSeconds(2));

    assertThat(pair.isSelectionRequired()).isFalse();
    assertThat(pair.matches("de", "fr")).isTrue();
    assertThat(pair.matches("en", "tr")).isFalse();
    assertThat(pair.isSelectionLocked()).isTrue();
    assertThat(pair.getLockedAt()).isEqualTo(now.plusSeconds(2));
  }

  @Test
  void pendingSelectionIsUnlockedUntilRetained() {
    Instant now = Instant.parse("2026-01-15T12:00:00Z");
    AccountLanguagePairEntity pair = AccountLanguagePairEntity.pending(UUID.randomUUID(), now);
    assertThat(pair.isSelectionRequired()).isTrue();
    assertThat(pair.isSelectionLocked()).isFalse();
    assertThat(pair.getSourceLanguage()).isNull();
  }
}
