package life.awordlater.ai.provider;

import org.springframework.transaction.support.TransactionSynchronizationManager;

public class MockAiDictionaryValidator implements AiDictionaryValidator {

  private final MockAiControl control;

  public MockAiDictionaryValidator(MockAiControl control) {
    this.control = control;
  }

  @Override
  public DictionaryValidationResult validate(DictionaryValidationRequest request) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("AI validator must not run inside a database transaction");
    }
    control.recordValidator();
    sleep(control.validatorLatency());
    MockAiControl.Mode mode = control.validatorMode();
    if (mode == MockAiControl.Mode.DEFAULT) {
      mode = control.generatorMode();
    }
    return switch (mode) {
      case TIMEOUT -> {
        sleep(java.time.Duration.ofSeconds(30));
        yield DictionaryValidationResult.providerError();
      }
      case UNAVAILABLE -> DictionaryValidationResult.providerError();
      case CORRECTION_REQUIRED, SUCCESSFUL_CORRECTION -> {
        if (control.validatorInvocations() == 1) {
          yield DictionaryValidationResult.correction("tighten sense wording");
        }
        yield mode == MockAiControl.Mode.SUCCESSFUL_CORRECTION
            ? DictionaryValidationResult.approved()
            : DictionaryValidationResult.rejected();
      }
      case FINAL_REJECTION -> DictionaryValidationResult.rejected();
      default -> DictionaryValidationResult.approved();
    };
  }

  @Override
  public String providerName() {
    return "MOCK";
  }

  private static void sleep(java.time.Duration duration) {
    if (duration == null || duration.isZero() || duration.isNegative()) {
      return;
    }
    try {
      Thread.sleep(duration);
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }
}
