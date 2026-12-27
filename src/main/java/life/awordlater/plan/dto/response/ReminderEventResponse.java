package life.awordlater.plan.dto.response;

import java.time.Instant;
import java.util.UUID;

public record ReminderEventResponse(Instant at, UUID wordId) {}
