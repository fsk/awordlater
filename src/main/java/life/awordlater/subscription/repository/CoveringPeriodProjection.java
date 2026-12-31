package life.awordlater.subscription.repository;

import java.time.Instant;

public interface CoveringPeriodProjection {

  String getPlan();

  Instant getCoverageStartAt();

  Instant getCoverageEndAt();
}
