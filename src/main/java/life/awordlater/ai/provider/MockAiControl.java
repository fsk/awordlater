package life.awordlater.ai.provider;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import life.awordlater.ai.model.DictionaryKey;

public class MockAiControl {

  public enum Mode {
    DEFAULT,
    TIMEOUT,
    UNAVAILABLE,
    MALFORMED,
    EMPTY,
    EXCESSIVE_MEANINGS,
    INVALID_RELATIONS,
    WRONG_LANGUAGE,
    CORRECTION_REQUIRED,
    SUCCESSFUL_CORRECTION,
    FINAL_REJECTION,
    SPELLING
  }

  private volatile Mode generatorMode = Mode.DEFAULT;
  private volatile Mode validatorMode = Mode.DEFAULT;
  private volatile Duration generatorLatency = Duration.ZERO;
  private volatile Duration validatorLatency = Duration.ZERO;
  private final AtomicInteger generatorInvocations = new AtomicInteger();
  private final AtomicInteger validatorInvocations = new AtomicInteger();
  private final Map<DictionaryKey, DictionaryGenerationResult> fixtures = new ConcurrentHashMap<>();

  public void reset() {
    generatorMode = Mode.DEFAULT;
    validatorMode = Mode.DEFAULT;
    generatorLatency = Duration.ZERO;
    validatorLatency = Duration.ZERO;
    generatorInvocations.set(0);
    validatorInvocations.set(0);
    fixtures.clear();
  }

  public void setGeneratorMode(Mode generatorMode) {
    this.generatorMode = generatorMode;
  }

  public void setValidatorMode(Mode validatorMode) {
    this.validatorMode = validatorMode;
  }

  public void setGeneratorLatency(Duration generatorLatency) {
    this.generatorLatency = generatorLatency;
  }

  public void setValidatorLatency(Duration validatorLatency) {
    this.validatorLatency = validatorLatency;
  }

  public Mode generatorMode() {
    return generatorMode;
  }

  public Mode validatorMode() {
    return validatorMode;
  }

  public Duration generatorLatency() {
    return generatorLatency;
  }

  public Duration validatorLatency() {
    return validatorLatency;
  }

  public int generatorInvocations() {
    return generatorInvocations.get();
  }

  public int validatorInvocations() {
    return validatorInvocations.get();
  }

  public void recordGenerator() {
    generatorInvocations.incrementAndGet();
  }

  public void recordValidator() {
    validatorInvocations.incrementAndGet();
  }

  public void register(DictionaryKey key, DictionaryGenerationResult result) {
    fixtures.put(key, result);
  }

  public DictionaryGenerationResult fixture(DictionaryKey key) {
    return fixtures.get(key);
  }
}
