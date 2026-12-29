package life.awordlater.performance;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.core.env.Environment;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class CollectionBatchSizeIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired EntityManagerFactory entityManagerFactory;
  @Autowired Environment environment;

  @Test
  void productionDefaultBatchFetchSizeIsAppliedToWordCollections() {
    assertThat(environment.getProperty("spring.jpa.properties.hibernate.default_batch_fetch_size"))
        .isEqualTo("128");
    assertThat(CollectionBatchSizeInspector.verifiedEffectiveBatchSize(entityManagerFactory))
        .isEqualTo(128);
  }
}
