package life.awordlater.ai.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

@Component
public class AiMetrics {

  private final Counter generationAttempts;
  private final Counter generationSuccess;
  private final Counter generationFailed;
  private final Counter validationAttempts;
  private final Counter validationRejected;
  private final Counter correctionAttempts;
  private final Counter spellingSuggestions;
  private final Counter cacheHits;
  private final Counter cacheMisses;
  private final Counter dictionaryHits;
  private final Counter quotaReserved;
  private final Counter quotaConsumed;
  private final Counter quotaReleased;
  private final Counter quotaExpired;
  private final Counter quotaExhausted;
  private final Counter providerTimeout;
  private final Counter providerOverload;
  private final Counter leaseTakeover;
  private final Timer providerDuration;
  private final MeterRegistry registry;

  public AiMetrics(MeterRegistry registry) {
    this.registry = registry;
    this.generationAttempts = registry.counter("ai.generation.attempts");
    this.generationSuccess = registry.counter("ai.generation.success");
    this.generationFailed = registry.counter("ai.generation.failed");
    this.validationAttempts = registry.counter("ai.validation.attempts");
    this.validationRejected = registry.counter("ai.validation.rejected");
    this.correctionAttempts = registry.counter("ai.correction.attempts");
    this.spellingSuggestions = registry.counter("ai.spelling.suggestions");
    this.cacheHits = registry.counter("ai.cache.hits");
    this.cacheMisses = registry.counter("ai.cache.misses");
    this.dictionaryHits = registry.counter("ai.dictionary.hits");
    this.quotaReserved = registry.counter("ai.quota.reserved");
    this.quotaConsumed = registry.counter("ai.quota.consumed");
    this.quotaReleased = registry.counter("ai.quota.released");
    this.quotaExpired = registry.counter("ai.quota.expired");
    this.quotaExhausted = registry.counter("ai.quota.exhausted");
    this.providerTimeout = registry.counter("ai.provider.timeout");
    this.providerOverload = registry.counter("ai.provider.overload");
    this.leaseTakeover = registry.counter("ai.generation.lease.takeover");
    this.providerDuration = registry.timer("ai.provider.duration");
  }

  public void generationAttempt() {
    generationAttempts.increment();
  }

  public void generationSuccess() {
    generationSuccess.increment();
  }

  public void generationFailed() {
    generationFailed.increment();
  }

  public void validationAttempt() {
    validationAttempts.increment();
  }

  public void validationRejected() {
    validationRejected.increment();
  }

  public void correctionAttempt() {
    correctionAttempts.increment();
  }

  public void spellingSuggestion() {
    spellingSuggestions.increment();
  }

  public void cacheHit() {
    cacheHits.increment();
  }

  public void cacheMiss() {
    cacheMisses.increment();
  }

  public void dictionaryHit() {
    dictionaryHits.increment();
  }

  public void quotaReserved() {
    quotaReserved.increment();
  }

  public void quotaConsumed() {
    quotaConsumed.increment();
  }

  public void quotaReleased() {
    quotaReleased.increment();
  }

  public void quotaExpired() {
    quotaExpired.increment();
  }

  public void quotaExhausted() {
    quotaExhausted.increment();
  }

  public void providerTimeout() {
    providerTimeout.increment();
  }

  public void providerOverload() {
    providerOverload.increment();
  }

  public void leaseTakeover() {
    leaseTakeover.increment();
  }

  public void recordProviderDuration(long nanos) {
    providerDuration.record(nanos, TimeUnit.NANOSECONDS);
  }

  public MeterRegistry registry() {
    return registry;
  }
}
