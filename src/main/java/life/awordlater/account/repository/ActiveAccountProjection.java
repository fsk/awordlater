package life.awordlater.account.repository;

import java.util.UUID;

public record ActiveAccountProjection(UUID id, String timeZone, boolean premium) {}
