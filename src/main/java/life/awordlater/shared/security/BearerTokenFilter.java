package life.awordlater.shared.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.exception.PersistenceErrorTranslator;
import life.awordlater.shared.exception.PersistenceExceptionClassifier;
import life.awordlater.shared.exception.PersistenceFailure;
import life.awordlater.shared.exception.SafeDiagnostics;
import life.awordlater.shared.logging.TraceIdFilter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.springframework.web.filter.OncePerRequestFilter;

@Slf4j
@Component
@RequiredArgsConstructor
public class BearerTokenFilter extends OncePerRequestFilter {

  private final TokenService tokens;
  private final AuthenticatedAccountLookup accounts;
  private final Clock clock;
  private final PersistenceExceptionClassifier classifier;
  private final PersistenceErrorTranslator translator;

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header != null && header.startsWith("Bearer ")) {
      String token = header.substring(7);
      if (tokens.isWellFormed(token)) {
        try {
          accounts
              .findActiveByTokenDigest(tokens.digest(token), clock.instant())
              .ifPresent(
                  principal -> {
                    var authentication =
                        new UsernamePasswordAuthenticationToken(principal, token, List.of());
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                  });
        } catch (DataAccessException | TransactionException exception) {
          PersistenceFailure failure = classifier.classify(exception);
          ErrorCode errorCode = translator.infrastructure(failure);
          log.error(
              "event=authentication_persistence_failure errorCode={} httpStatus={} exceptionType={} diagnostics={} method={} path={} traceId={}",
              errorCode,
              HttpStatus.INTERNAL_SERVER_ERROR.value(),
              SafeDiagnostics.exceptionType(exception),
              SafeDiagnostics.persistenceSummary(failure),
              request.getMethod(),
              SafeDiagnostics.diagnosticPath(request),
              MDC.get(TraceIdFilter.TRACE_ID));
          response.setStatus(HttpStatus.INTERNAL_SERVER_ERROR.value());
          return;
        }
      }
    }
    filterChain.doFilter(request, response);
  }
}
