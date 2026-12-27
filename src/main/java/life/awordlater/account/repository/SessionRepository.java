package life.awordlater.account.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.account.entity.SessionEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface SessionRepository extends JpaRepository<SessionEntity, UUID> {

  Optional<SessionEntity> findByTokenDigestAndExpiresAtAfter(String tokenDigest, Instant now);

  @Query(
      """
      select new life.awordlater.account.repository.ActiveAccountProjection(
          account.id, account.timeZone, account.premium)
      from SessionEntity session, AccountEntity account
      where session.tokenDigest = :tokenDigest
        and session.expiresAt > :now
        and account.id = session.ownerId
      """)
  Optional<ActiveAccountProjection> findActiveAccount(
      @Param("tokenDigest") String tokenDigest, @Param("now") Instant now);

  void deleteByTokenDigest(String tokenDigest);
}
