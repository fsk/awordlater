package life.awordlater.shared.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.servlet.HandlerMapping;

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
  void sanitizePathDropsQueryStringAndRedactsUuid() {
    assertThat(SafeDiagnostics.sanitizePath("/v1/words?token=secret")).isEqualTo("/v1/words");
    assertThat(
            SafeDiagnostics.sanitizePath(
                "/v1/words/11111111-1111-1111-1111-111111111111?email=a@example.org"))
        .isEqualTo("/v1/words/{id}");
  }

  @Test
  void diagnosticPathPrefersRouteTemplate() {
    MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/v1/words/abc");
    request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/v1/words/{id}");

    assertThat(SafeDiagnostics.diagnosticPath(request)).isEqualTo("/v1/words/{id}");
  }

  @Test
  void diagnosticPathUsesUnresolvedFallbackWhenTemplateIsMissing() {
    MockHttpServletRequest request =
        new MockHttpServletRequest("GET", "/v1/words/privacy-path-MARKER");
    request.setQueryString("secret=privacy-query-MARKER");

    assertThat(SafeDiagnostics.diagnosticPath(request))
        .isEqualTo(SafeDiagnostics.UNRESOLVED_ROUTE)
        .doesNotContain("privacy-path-MARKER")
        .doesNotContain("privacy-query-MARKER");
  }

  @Test
  void diagnosticPathSanitizesTrustedTemplates() {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/words");
    request.setAttribute(
        HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE,
        "/v1/words\r\nforged=true" + "x".repeat(200));

    String path = SafeDiagnostics.diagnosticPath(request);

    assertThat(path).doesNotContain("\r").doesNotContain("\n");
    assertThat(path.length()).isLessThanOrEqualTo(128);
  }

  @Test
  void sanitizeRemovesControlCharactersAndTruncates() {
    String injected = "/v1/words\r\nforged=true" + "x".repeat(200);

    String sanitized = SafeDiagnostics.sanitizePath(injected);

    assertThat(sanitized).doesNotContain("\r").doesNotContain("\n");
    assertThat(sanitized.length()).isLessThanOrEqualTo(128);
  }

  @Test
  void sanitizePathDropsQueryWhenThePathStartsWithAQuestionMark() {
    assertThat(SafeDiagnostics.sanitizePath("?token=secret")).isEqualTo("/");
  }

  @Test
  void diagnosticFallbacksStaySafe() {
    assertThat(SafeDiagnostics.diagnosticPath(null)).isEqualTo(SafeDiagnostics.UNRESOLVED_ROUTE);
    assertThat(SafeDiagnostics.sanitizePath(null)).isEqualTo("/");
    assertThat(SafeDiagnostics.sanitizePath("  ")).isEqualTo("/");
    assertThat(SafeDiagnostics.sanitize(null)).isEqualTo("/");
    assertThat(SafeDiagnostics.exceptionType(null)).isEqualTo("unknown");
    assertThat(SafeDiagnostics.exceptionType(new IllegalStateException("secret")))
        .isEqualTo(IllegalStateException.class.getName());
    assertThat(SafeDiagnostics.persistenceSummary(null)).isEqualTo("kind=UNKNOWN");

    MockHttpServletRequest blankTemplate = new MockHttpServletRequest("GET", "/v1/words");
    blankTemplate.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, " ");
    assertThat(SafeDiagnostics.diagnosticPath(blankTemplate))
        .isEqualTo(SafeDiagnostics.UNRESOLVED_ROUTE);

    MockHttpServletRequest encoded =
        new MockHttpServletRequest("GET", "/v1/words/%70rivacy-encoded-MARKER");
    assertThat(SafeDiagnostics.diagnosticPath(encoded))
        .isEqualTo(SafeDiagnostics.UNRESOLVED_ROUTE)
        .doesNotContain("privacy-encoded-MARKER");
  }
}
