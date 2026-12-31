package life.awordlater.subscription.repository;

import java.math.BigDecimal;
import java.util.UUID;

public record RefundTotalProjection(UUID originalTransactionId, BigDecimal refundedAmount) {}
