package life.awordlater.subscription.model;

import java.util.UUID;

public record EventProcessingResult(
    EventProcessingOutcome outcome, UUID subscriptionId, String providerEventId) {}
