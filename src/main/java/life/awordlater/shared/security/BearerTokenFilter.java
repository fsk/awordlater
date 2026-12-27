package life.awordlater.shared.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@RequiredArgsConstructor
public class BearerTokenFilter extends OncePerRequestFilter {

  private final TokenService tokens;
  private final AuthenticatedAccountLookup accounts;
  private final Clock clock;

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    String header = request.getHeader(HttpHeaders.AUTHORIZATION);
    if (header != null && header.startsWith("Bearer ")) {
      String token = header.substring(7);
      if (tokens.isWellFormed(token)) {
        accounts
            .findActiveByTokenDigest(tokens.digest(token), clock.instant())
            .ifPresent(
                principal -> {
                  var authentication =
                      new UsernamePasswordAuthenticationToken(principal, token, List.of());
                  SecurityContextHolder.getContext().setAuthentication(authentication);
                });
      }
    }
    filterChain.doFilter(request, response);
  }
}
