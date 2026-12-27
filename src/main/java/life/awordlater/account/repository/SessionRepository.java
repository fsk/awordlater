package life.awordlater.account.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.account.entity.SessionEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SessionRepository extends JpaRepository<SessionEntity, UUID> {

  Optional<SessionEntity> findByTokenDigestAndExpiresAtAfter(String tokenDigest, Instant now);

  void deleteByTokenDigest(String tokenDigest);
}
