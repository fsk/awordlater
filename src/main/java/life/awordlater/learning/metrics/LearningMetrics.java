package life.awordlater.learning.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

@Component
public class LearningMetrics {

  private final MeterRegistry registry;
  private final Counter selected;
  private final Counter remembered;
  private final Counter notRemembered;
  private final Counter cycleCompleted;
  private final Counter spacedDue;
  private final Counter learnedMarked;
  private final Counter learnedReactivated;
  private final Counter assessmentReplayed;
  private final Counter staleRejected;
  private final Counter retentionSuccess;
  private final Counter retentionFailure;
  private final Counter noDue;
  private final Timer selectionDuration;

  public LearningMetrics(MeterRegistry registry) {
    this.registry = registry;
    this.selected = registry.counter("learning.cards.selected");
    this.remembered = registry.counter("learning.assessments.remembered");
    this.notRemembered = registry.counter("learning.assessments.not_remembered");
    this.cycleCompleted = registry.counter("learning.random.cycle.completed");
    this.spacedDue = registry.counter("learning.spaced.due");
    this.learnedMarked = registry.counter("learning.learned.marked");
    this.learnedReactivated = registry.counter("learning.learned.reactivated");
    this.assessmentReplayed = registry.counter("learning.assessment.replayed");
    this.staleRejected = registry.counter("learning.assessment.stale");
    this.retentionSuccess = registry.counter("learning.retention.success");
    this.retentionFailure = registry.counter("learning.retention.failure");
    this.noDue = registry.counter("learning.selection.no_due");
    this.selectionDuration = registry.timer("learning.selection.duration");
  }

  public void selected() {
    selected.increment();
  }

  public void selected(String mode, String category, String profile) {
    selected.increment();
    registry.counter("learning.cards.selected.mode", "mode", mode).increment();
    if (category != null) {
      registry.counter("learning.cards.selected.category", "category", category).increment();
    }
    if (profile != null) {
      registry.counter("learning.adaptive.profile", "profile", profile).increment();
    }
  }

  public void remembered() {
    remembered.increment();
  }

  public void notRemembered() {
    notRemembered.increment();
  }

  public void cycleCompleted() {
    cycleCompleted.increment();
  }

  public void spacedDue() {
    spacedDue.increment();
  }

  public void learnedMarked() {
    learnedMarked.increment();
  }

  public void learnedReactivated() {
    learnedReactivated.increment();
  }

  public void assessmentReplayed() {
    assessmentReplayed.increment();
  }

  public void staleRejected() {
    staleRejected.increment();
  }

  public void retentionSuccess() {
    retentionSuccess.increment();
  }

  public void retentionFailure() {
    retentionFailure.increment();
  }

  public void noDue() {
    noDue.increment();
  }

  public void recordSelection(long nanos) {
    selectionDuration.record(nanos, TimeUnit.NANOSECONDS);
  }
}
