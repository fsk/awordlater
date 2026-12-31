package life.awordlater.subscription.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import life.awordlater.subscription.model.SubscriptionPlan;

public record PaymentCoverageProjection(
    UUID id,
    Instant coverageStartAt,
    Instant coverageEndAt,
    SubscriptionPlan purchasedPlan,
    BigDecimal amount) {}
