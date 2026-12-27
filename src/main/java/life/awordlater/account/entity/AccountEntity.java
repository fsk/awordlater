package life.awordlater.account.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import life.awordlater.shared.persistence.VersionedEntity;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "accounts")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AccountEntity extends VersionedEntity {

  @Column(nullable = false, unique = true, length = 254)
  private String email;

  @Column(name = "password_hash", nullable = false)
  private String passwordHash;

  @Column(name = "time_zone", nullable = false)
  private String timeZone;

  @Column(nullable = false)
  private boolean premium;

  @Builder
  private AccountEntity(String email, String passwordHash, String timeZone, boolean premium) {
    this.email = email;
    this.passwordHash = passwordHash;
    this.timeZone = timeZone;
    this.premium = premium;
  }
}
