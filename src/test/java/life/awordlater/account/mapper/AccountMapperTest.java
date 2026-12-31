package life.awordlater.account.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import life.awordlater.account.entity.AccountEntity;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

class AccountMapperTest {

  private final AccountMapper mapper = Mappers.getMapper(AccountMapper.class);

  @Test
  void mapsNormalizedEmailEncodedPasswordAndTimeZone() {
    AccountEntity entity = mapper.toEntity("demo@example.org", "encoded-hash", "Europe/Istanbul");

    assertThat(entity.getEmail()).isEqualTo("demo@example.org");
    assertThat(entity.getPasswordHash()).isEqualTo("encoded-hash");
    assertThat(entity.getTimeZone()).isEqualTo("Europe/Istanbul");
    assertThat(entity.getId()).isNull();
    assertThat(entity.getCreatedAt()).isNull();
    assertThat(entity.getUpdatedAt()).isNull();
    assertThat(entity.getVersion()).isNull();
  }

  @Test
  void storesOnlyTheProvidedPasswordHash() {
    String rawPassword = "sample-pass-123";
    AccountEntity entity = mapper.toEntity("demo@example.org", "bcrypt-digest", "UTC");

    assertThat(entity.getPasswordHash()).isEqualTo("bcrypt-digest");
    assertThat(entity.getPasswordHash()).isNotEqualTo(rawPassword);
  }
}
