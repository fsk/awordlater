package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RepeatedMeasurementsTest {

  @Test
  void measureOwnsWarmupAndRecordsExactInvocationCounts() {
    AtomicInteger invocations = new AtomicInteger();

    Map<String, Object> report =
        RepeatedMeasurements.measure("counted", 3, 5, invocations::incrementAndGet);

    assertThat(invocations.get()).isEqualTo(8);
    assertThat(report.get("warmupCount")).isEqualTo(3);
    assertThat(report.get("measuredSamples")).isEqualTo(5);
    assertThat(report.get("successfulSampleCount")).isEqualTo(5);
    assertThat(report.get("actualInvocations")).isEqualTo(8);
  }

  @Test
  void separateWarmupIsNotRequiredBeforeMeasure() {
    AtomicInteger invocations = new AtomicInteger();

    RepeatedMeasurements.measure("single-owner", 2, 2, invocations::incrementAndGet);

    assertThat(invocations.get()).isEqualTo(4);
  }
}
