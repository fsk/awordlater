package life.awordlater.word.repository;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.word.entity.WordEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface WordRepository extends JpaRepository<WordEntity, UUID> {

  @Query(
      """
      select w
      from WordEntity w
      where w.ownerId = :ownerId
        and w.deletedAt is null
        and (
          :premium = true
          or (
            :sourceLanguage is not null
            and w.sourceLanguage = :sourceLanguage
            and w.targetLanguage = :targetLanguage
          )
        )
        and (:learned is null or (:learned = true and w.learnedAt is not null)
          or (:learned = false and w.learnedAt is null))
      order by w.updatedAt desc
      """)
  List<WordEntity> findAccessible(
      @Param("ownerId") UUID ownerId,
      @Param("premium") boolean premium,
      @Param("sourceLanguage") String sourceLanguage,
      @Param("targetLanguage") String targetLanguage,
      @Param("learned") Boolean learned,
      Pageable pageable);

  @Query(
      """
      select w
      from WordEntity w
      where w.ownerId = :ownerId
        and w.deletedAt is not null
        and w.deletedAt > :cutoff
        and (
          :premium = true
          or (
            :sourceLanguage is not null
            and w.sourceLanguage = :sourceLanguage
            and w.targetLanguage = :targetLanguage
          )
        )
      order by w.deletedAt desc
      """)
  List<WordEntity> findAccessibleRecycled(
      @Param("ownerId") UUID ownerId,
      @Param("premium") boolean premium,
      @Param("sourceLanguage") String sourceLanguage,
      @Param("targetLanguage") String targetLanguage,
      @Param("cutoff") Instant cutoff,
      Pageable pageable);

  @Query(
      """
      select w.id
      from WordEntity w
      where w.ownerId = :ownerId
        and w.deletedAt is null
        and (
          :premium = true
          or (
            :selectionRequired = false
            and (
              (
                :sourceLanguage is not null
                and w.sourceLanguage = :sourceLanguage
                and w.targetLanguage = :targetLanguage
              )
              or (
                :sourceLanguage is null
                and not exists (
                  select 1
                  from WordEntity other
                  where other.ownerId = :ownerId
                    and (
                      other.sourceLanguage <> w.sourceLanguage
                      or other.targetLanguage <> w.targetLanguage
                    )
                )
              )
            )
          )
        )
      """)
  List<UUID> findEligiblePlanIds(
      @Param("ownerId") UUID ownerId,
      @Param("premium") boolean premium,
      @Param("selectionRequired") boolean selectionRequired,
      @Param("sourceLanguage") String sourceLanguage,
      @Param("targetLanguage") String targetLanguage);

  Optional<WordEntity> findByOwnerIdAndNormalizedWordAndSourceLanguageAndTargetLanguage(
      UUID ownerId, String normalizedWord, String sourceLanguage, String targetLanguage);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query(
      """
      select w from WordEntity w
      where w.ownerId = :ownerId
        and w.normalizedWord = :normalizedWord
        and w.sourceLanguage = :sourceLanguage
        and w.targetLanguage = :targetLanguage
      """)
  Optional<WordEntity> findLockedByIdentity(
      @Param("ownerId") UUID ownerId,
      @Param("normalizedWord") String normalizedWord,
      @Param("sourceLanguage") String sourceLanguage,
      @Param("targetLanguage") String targetLanguage);

  @Query(
      """
      select w.id
      from WordEntity w
      where w.ownerId = :ownerId
        and w.deletedAt is null
      """)
  List<UUID> findIdsByOwnerId(@Param("ownerId") UUID ownerId);

  @Query(
      """
      select distinct concat(w.sourceLanguage, '->', w.targetLanguage)
      from WordEntity w
      where w.ownerId = :ownerId
      """)
  List<String> findClassifiedPairs(@Param("ownerId") UUID ownerId);

  Optional<WordEntity> findByIdAndOwnerId(UUID id, UUID ownerId);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select w from WordEntity w where w.id = :id and w.ownerId = :ownerId")
  Optional<WordEntity> findLockedByIdAndOwnerId(
      @Param("id") UUID id, @Param("ownerId") UUID ownerId);

  @Query(
      value =
          """
          select id from words
          where deleted_at is not null
            and deleted_at <= :cutoff
          order by deleted_at, id
          limit :batchSize
          for update skip locked
          """,
      nativeQuery = true)
  List<UUID> lockExpiredIds(
      @Param("cutoff") java.time.Instant cutoff, @Param("batchSize") int batchSize);
}
