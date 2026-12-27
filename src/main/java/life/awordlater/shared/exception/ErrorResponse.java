package life.awordlater.shared.exception;

import java.time.Instant;

public record ErrorResponse(
    String code, String message, Instant timestamp, String traceId, String path) {}
