package life.awordlater.account.repository;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import life.awordlater.account.entity.AccountEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AccountRepository extends JpaRepository<AccountEntity, UUID> {

  Optional<AccountEntity> findByEmail(String email);

  boolean existsByEmail(String email);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select account from AccountEntity account where account.id = :id")
  Optional<AccountEntity> findByIdForUpdate(@Param("id") UUID id);
}
