package life.awordlater.device.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.regex.Pattern;
import life.awordlater.device.service.DeviceAccessService;
import life.awordlater.device.service.DeviceService;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@RequiredArgsConstructor
public class DeviceAccessFilter extends OncePerRequestFilter {

  private static final Pattern DEVICE_ID =
      Pattern.compile(
          "^/v1/me/devices/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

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

  static boolean recoveryPath(HttpServletRequest request) {
    String path = request.getRequestURI();
    String method = request.getMethod();
    if (HttpMethod.GET.matches(method) && "/v1/me".equals(path)) {
      return true;
    }
    if (HttpMethod.POST.matches(method) && "/v1/logout".equals(path)) {
      return true;
    }
    if (HttpMethod.GET.matches(method) && "/v1/me/devices".equals(path)) {
      return true;
    }
    if (HttpMethod.POST.matches(method) && "/v1/me/devices/retain".equals(path)) {
      return true;
    }
    if ((HttpMethod.PATCH.matches(method) || HttpMethod.DELETE.matches(method))
        && DEVICE_ID.matcher(path).matches()) {
      return true;
    }
    if ((HttpMethod.GET.matches(method) || HttpMethod.POST.matches(method))
        && "/v1/me/language-pair".equals(path)) {
      return true;
    }
    return HttpMethod.GET.matches(method) && "/v1/words/recycle-bin".equals(path);
  }
}
