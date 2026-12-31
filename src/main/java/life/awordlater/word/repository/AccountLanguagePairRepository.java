package life.awordlater.word.repository;

import java.util.UUID;
import life.awordlater.word.entity.AccountLanguagePairEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountLanguagePairRepository
    extends JpaRepository<AccountLanguagePairEntity, UUID> {}
