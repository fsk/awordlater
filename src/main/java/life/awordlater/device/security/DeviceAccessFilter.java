package life.awordlater.device.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import life.awordlater.device.service.DeviceAccessService;
import life.awordlater.device.service.DeviceService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@RequiredArgsConstructor
public class DeviceAccessFilter extends OncePerRequestFilter {

  private final DeviceAccessService deviceAccess;
  private final DeviceService devices;

  @Override
  protected void doFilterInternal(
      HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
      throws ServletException, IOException {
    Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
    if (authentication != null
        && authentication.getPrincipal() instanceof AccountPrincipal principal) {
      devices.touchCurrent(request.getHeader(HttpHeaders.AUTHORIZATION));
      if (!recoveryPath(request)) {
        try {
          deviceAccess.requireOrdinaryAccess(principal.id());
        } catch (BusinessException exception) {
          if (exception.errorCode() == ErrorCode.DEVICE_SELECTION_REQUIRED) {
            response.setStatus(ErrorCode.DEVICE_SELECTION_REQUIRED.status().value());
            return;
          }
          throw exception;
        }
      }
    }
    filterChain.doFilter(request, response);
  }

  private static boolean recoveryPath(HttpServletRequest request) {
    String path = request.getRequestURI();
    return "/v1/me".equals(path)
        || "/v1/logout".equals(path)
        || path.startsWith("/v1/me/devices")
        || path.startsWith("/v2/me/language-pair")
        || "/v2/words/recycle-bin".equals(path);
  }
}
