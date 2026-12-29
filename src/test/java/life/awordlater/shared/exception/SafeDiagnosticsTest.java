package life.awordlater.shared.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SafeDiagnosticsTest {

  @Test
  void persistenceSummaryOmitsRawDatabaseMessages() {
    PersistenceFailure failure =
        new PersistenceFailure(
            PersistenceFailure.Kind.CHECK_VIOLATION,
            "23514",
            "ck_word_meanings_not_blank",
            "PSQLException");

    String summary = SafeDiagnostics.persistenceSummary(failure);

    assertThat(summary)
        .contains("23514")
        .contains("ck_word_meanings_not_blank")
        .doesNotContain("password")
        .doesNotContain("token");
  }

  @Test
  void sanitizePathDropsQueryString() {
    assertThat(SafeDiagnostics.sanitizePath("/v1/words?token=secret")).isEqualTo("/v1/words");
  }
}
