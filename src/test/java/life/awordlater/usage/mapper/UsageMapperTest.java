package life.awordlater.usage.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import life.awordlater.usage.dto.response.UsageCountsResponse;
import life.awordlater.usage.dto.response.UsageResponse;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;

class UsageMapperTest {

  private final UsageMapper mapper = Mappers.getMapper(UsageMapper.class);

  @Test
  void mapsMissingUsageAsZeroCountsInResponse() {
    UsageCountsResponse used = new UsageCountsResponse(0, 0);

    UsageResponse response =
        mapper.toResponse(false, LocalDate.parse("2026-12-27"), "Europe/Istanbul", used);

    assertThat(response.premium()).isFalse();
    assertThat(response.day()).isEqualTo(LocalDate.parse("2026-12-27"));
    assertThat(response.zone()).isEqualTo("Europe/Istanbul");
    assertThat(response.used().additions()).isZero();
    assertThat(response.used().reminders()).isZero();
  }

  @Test
  void preservesResponsePropertyNames() {
    UsageResponse response =
        mapper.toResponse(
            true, LocalDate.parse("2026-12-28"), "UTC", new UsageCountsResponse(1, 2));

    assertThat(response)
        .extracting("premium", "day", "zone", "used.additions", "used.reminders")
        .containsExactly(true, LocalDate.parse("2026-12-28"), "UTC", 1, 2);
  }
}
