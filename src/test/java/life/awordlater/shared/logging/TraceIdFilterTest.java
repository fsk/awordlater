package life.awordlater.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class TraceIdFilterTest {

  private final TraceIdFilter filter = new TraceIdFilter();

  @AfterEach
  void clearMdc() {
    MDC.clear();
  }

  @Test
  void generatesTraceIdWhenHeaderMissingOrInvalid() throws Exception {
    MockHttpServletResponse missing = new MockHttpServletResponse();
    filter.doFilter(new MockHttpServletRequest(), missing, noop());
    assertThat(missing.getHeader(TraceIdFilter.TRACE_HEADER)).isNotBlank();

    MockHttpServletRequest invalid = new MockHttpServletRequest();
    invalid.addHeader(TraceIdFilter.TRACE_HEADER, "bad id");
    MockHttpServletResponse invalidResponse = new MockHttpServletResponse();
    filter.doFilter(invalid, invalidResponse, noop());
    assertThat(invalidResponse.getHeader(TraceIdFilter.TRACE_HEADER)).isNotEqualTo("bad id");
  }

  @Test
  void preservesValidTraceIdAndClearsMdc() throws Exception {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader(TraceIdFilter.TRACE_HEADER, "trace-id-01");
    MockHttpServletResponse response = new MockHttpServletResponse();
    filter.doFilter(
        request,
        response,
        (req, res) -> assertThat(MDC.get(TraceIdFilter.TRACE_ID)).isEqualTo("trace-id-01"));

    assertThat(response.getHeader(TraceIdFilter.TRACE_HEADER)).isEqualTo("trace-id-01");
    assertThat(MDC.get(TraceIdFilter.TRACE_ID)).isNull();
  }

  private static FilterChain noop() {
    return (request, response) -> {};
  }
}
