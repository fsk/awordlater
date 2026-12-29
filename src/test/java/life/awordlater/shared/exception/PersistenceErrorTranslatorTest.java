package life.awordlater.shared.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PersistenceErrorTranslatorTest {

  private final PersistenceErrorTranslator translator = new PersistenceErrorTranslator();

  @Test
  void mapsKnownBusinessConflictsAndConnectionFailures() {
    assertThat(
            translator.businessConflict(
                new PersistenceFailure(
                    PersistenceFailure.Kind.DUPLICATE_EMAIL, "23505", "uq_accounts_email", "x")))
        .contains(ErrorCode.EMAIL_ALREADY_EXISTS);
    assertThat(
            translator.businessConflict(
                new PersistenceFailure(
                    PersistenceFailure.Kind.PLAN_IDEMPOTENCY,
                    "23505",
                    "uq_plans_owner_client_plan",
                    "x")))
        .contains(ErrorCode.PLAN_IDEMPOTENCY_CONFLICT);
    assertThat(
            translator.businessConflict(
                new PersistenceFailure(
                    PersistenceFailure.Kind.UNIQUE_VIOLATION,
                    "23505",
                    "uq_sessions_token_digest",
                    "x")))
        .isEmpty();
    assertThat(
            translator.infrastructure(
                new PersistenceFailure(PersistenceFailure.Kind.CONNECTION, "08006", null, "x")))
        .isEqualTo(ErrorCode.DATABASE_UNAVAILABLE);
    assertThat(
            translator.infrastructure(
                new PersistenceFailure(PersistenceFailure.Kind.UNKNOWN, null, null, "x")))
        .isEqualTo(ErrorCode.INTERNAL_SERVER_ERROR);
  }
}
