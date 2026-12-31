package life.awordlater.word.policy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class RecycleRetentionPolicyTest {

  @Test
  void restoreIsAllowedOnlyBeforeTheThirtyDayBoundary() {
    Instant deletedAt = Instant.parse("2026-01-01T00:00:00Z");
    Instant before = deletedAt.plus(RecycleRetentionPolicy.RETENTION).minusNanos(1_000);
    Instant at = deletedAt.plus(RecycleRetentionPolicy.RETENTION);
    Instant after = at.plusNanos(1_000);

    assertThat(RecycleRetentionPolicy.restorable(deletedAt, before)).isTrue();
    assertThat(RecycleRetentionPolicy.expired(deletedAt, before)).isFalse();
    assertThat(RecycleRetentionPolicy.restorable(deletedAt, at)).isFalse();
    assertThat(RecycleRetentionPolicy.expired(deletedAt, at)).isTrue();
    assertThat(RecycleRetentionPolicy.restorable(deletedAt, after)).isFalse();
    assertThat(RecycleRetentionPolicy.expired(deletedAt, after)).isTrue();
    assertThat(RecycleRetentionPolicy.cutoff(at)).isEqualTo(deletedAt);
  }
}
