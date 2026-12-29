package life.awordlater.performance;

import jakarta.persistence.EntityManagerFactory;
import life.awordlater.word.entity.WordEntity;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.persister.collection.CollectionPersister;

final class CollectionBatchSizeInspector {

  private CollectionBatchSizeInspector() {}

  static int meaningsBatchSize(EntityManagerFactory entityManagerFactory) {
    return collectionBatchSize(entityManagerFactory, "meanings");
  }

  static int synonymsBatchSize(EntityManagerFactory entityManagerFactory) {
    return collectionBatchSize(entityManagerFactory, "synonyms");
  }

  static int verifiedEffectiveBatchSize(EntityManagerFactory entityManagerFactory) {
    int meanings = meaningsBatchSize(entityManagerFactory);
    int synonyms = synonymsBatchSize(entityManagerFactory);
    if (meanings != synonyms) {
      throw new IllegalStateException(
          "meanings batch size " + meanings + " differs from synonyms batch size " + synonyms);
    }
    return meanings;
  }

  private static int collectionBatchSize(
      EntityManagerFactory entityManagerFactory, String attribute) {
    SessionFactoryImplementor sessionFactory =
        entityManagerFactory.unwrap(SessionFactoryImplementor.class);
    CollectionPersister persister =
        sessionFactory
            .getMappingMetamodel()
            .getCollectionDescriptor(WordEntity.class.getName() + "." + attribute);
    return persister.getBatchSize();
  }
}
