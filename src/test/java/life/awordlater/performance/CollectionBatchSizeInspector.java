package life.awordlater.performance;

import jakarta.persistence.EntityManagerFactory;
import org.hibernate.engine.spi.SessionFactoryImplementor;

final class CollectionBatchSizeInspector {

  private CollectionBatchSizeInspector() {}

  static int verifiedEffectiveBatchSize(EntityManagerFactory entityManagerFactory) {
    SessionFactoryImplementor sessionFactory =
        entityManagerFactory.unwrap(SessionFactoryImplementor.class);
    return sessionFactory.getSessionFactoryOptions().getDefaultBatchFetchSize();
  }
}
