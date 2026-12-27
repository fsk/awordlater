package life.awordlater.usage.mapper;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import life.awordlater.usage.dto.response.UsageCountsResponse;
import life.awordlater.usage.dto.response.UsageResponse;
import life.awordlater.usage.entity.UsageDailyEntity;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.springframework.test.util.ReflectionTestUtils;

class UsageMapperTest {

  private final UsageMapper mapper = Mappers.getMapper(UsageMapper.class);

  @Test
  void mapsExistingUsageCounts() {
    UsageDailyEntity entity = usageRow(4, 7);

    UsageCountsResponse counts = mapper.toCounts(entity);

    assertThat(counts.additions()).isEqualTo(4);
    assertThat(counts.reminders()).isEqualTo(7);
  }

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
            true, LocalDate.parse("2026-12-28"), "UTC", mapper.toCounts(usageRow(1, 2)));

    assertThat(response)
        .extracting("premium", "day", "zone", "used.additions", "used.reminders")
        .containsExactly(true, LocalDate.parse("2026-12-28"), "UTC", 1, 2);
  }

  private static UsageDailyEntity usageRow(int additions, int reminders) {
    try {
      var constructor = UsageDailyEntity.class.getDeclaredConstructor();
      constructor.setAccessible(true);
      UsageDailyEntity entity = constructor.newInstance();
      ReflectionTestUtils.setField(entity, "additionCount", additions);
      ReflectionTestUtils.setField(entity, "reminderCount", reminders);
      return entity;
    } catch (ReflectiveOperationException exception) {
      throw new IllegalStateException(exception);
    }
  }
}
