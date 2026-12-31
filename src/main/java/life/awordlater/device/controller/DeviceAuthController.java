package life.awordlater.device.controller;

import jakarta.validation.Valid;
import life.awordlater.device.dto.request.DeviceLoginRequest;
import life.awordlater.device.dto.request.DeviceRegisterRequest;
import life.awordlater.device.dto.request.DeviceReplaceRequest;
import life.awordlater.device.dto.response.DeviceLoginResponse;
import life.awordlater.device.service.DeviceLoginResult;
import life.awordlater.device.service.DeviceService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v2")
@RequiredArgsConstructor
public class DeviceAuthController {

  private final DeviceService devices;

  @PostMapping("/register")
  @ResponseStatus(HttpStatus.CREATED)
  DeviceLoginResponse register(@Valid @RequestBody DeviceRegisterRequest request) {
    return devices.register(request);
  }

  @PostMapping("/login")
  ResponseEntity<Object> login(@Valid @RequestBody DeviceLoginRequest request) {
    DeviceLoginResult result = devices.login(request);
    if (result.limited()) {
      return ResponseEntity.status(HttpStatus.CONFLICT).body(result.limit());
    }
    return ResponseEntity.ok(result.session());
  }

  @PostMapping("/login/replace")
  DeviceLoginResponse replace(@Valid @RequestBody DeviceReplaceRequest request) {
    return devices.replace(request);
  }
}
