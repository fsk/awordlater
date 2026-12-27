package life.awordlater.shared.security;

import java.time.ZoneId;
import java.util.UUID;

public record AccountPrincipal(UUID id, ZoneId zone, boolean premium) {}
