package life.awordlater.word.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(
    name = "awordlater.recycle.enabled",
    havingValue = "true",
    matchIfMissing = true)
public class RecycleBinCleanupScheduler {

  private final RecycleBinService recycleBin;
  private final int batchSize;

  public RecycleBinCleanupScheduler(
      RecycleBinService recycleBin, @Value("${awordlater.recycle.batch-size:100}") int batchSize) {
    this.recycleBin = recycleBin;
    this.batchSize = batchSize;
  }

  @Scheduled(cron = "${awordlater.recycle.cron:0 15 3 * * *}")
  public void purgeExpired() {
    int processed;
    do {
      processed = recycleBin.purgeExpired(batchSize);
    } while (processed == batchSize);
  }
}
