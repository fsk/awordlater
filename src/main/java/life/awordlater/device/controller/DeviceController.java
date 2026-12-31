package life.awordlater.device.controller;

import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import life.awordlater.device.dto.request.DeviceRetainRequest;
import life.awordlater.device.dto.request.DeviceUpdateRequest;
import life.awordlater.device.dto.response.DeviceResponse;
import life.awordlater.device.service.DeviceService;
import life.awordlater.shared.security.AccountPrincipal;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/me/devices")
@RequiredArgsConstructor
public class DeviceController {

  private final DeviceService devices;

  @GetMapping
  List<DeviceResponse> list(
      @AuthenticationPrincipal AccountPrincipal principal,
      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
    return devices.list(principal, authorization);
  }

  @PatchMapping("/{deviceId}")
  DeviceResponse update(
      @AuthenticationPrincipal AccountPrincipal principal,
      @PathVariable UUID deviceId,
      @Valid @RequestBody DeviceUpdateRequest request,
      @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
    return devices.update(principal, deviceId, request, authorization);
  }

  @DeleteMapping("/{deviceId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void remove(@AuthenticationPrincipal AccountPrincipal principal, @PathVariable UUID deviceId) {
    devices.remove(principal, deviceId);
  }

  @PostMapping("/retain")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void retain(
      @AuthenticationPrincipal AccountPrincipal principal,
      @Valid @RequestBody DeviceRetainRequest request) {
    devices.retain(principal, request);
  }
}
