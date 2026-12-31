package life.awordlater.device.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import life.awordlater.account.entity.AccountEntity;
import life.awordlater.account.mapper.SessionMapper;
import life.awordlater.account.repository.SessionRepository;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.account.service.AccountService;
import life.awordlater.device.dto.request.DeviceLoginRequest;
import life.awordlater.device.dto.request.DeviceRegisterRequest;
import life.awordlater.device.dto.request.DeviceReplaceRequest;
import life.awordlater.device.dto.request.DeviceRetainRequest;
import life.awordlater.device.dto.request.DeviceUpdateRequest;
import life.awordlater.device.dto.response.DeviceLimitResponse;
import life.awordlater.device.dto.response.DeviceLoginResponse;
import life.awordlater.device.dto.response.DeviceResponse;
import life.awordlater.device.entity.DeviceEntity;
import life.awordlater.device.entity.DeviceSelectionTokenEntity;
import life.awordlater.device.mapper.DeviceMapper;
import life.awordlater.device.model.DevicePlatform;
import life.awordlater.device.policy.DeviceActivationPolicy;
import life.awordlater.device.repository.DeviceRepository;
import life.awordlater.device.repository.DeviceSelectionTokenRepository;
import life.awordlater.shared.configuration.properties.SessionProperties;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.shared.security.TokenService;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.service.EntitlementService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class DeviceService {

  static final Duration SELECTION_TTL = Duration.ofMinutes(10);

  private final AccountService accounts;
  private final SessionRepository sessions;
  private final DeviceRepository devices;
  private final DeviceSelectionTokenRepository selectionTokens;
  private final AccountLockService accountLocks;
  private final EntitlementService entitlements;
  private final DeviceAccessService deviceAccess;
  private final TokenService tokens;
  private final SessionMapper sessionMapper;
  private final DeviceMapper deviceMapper;
  private final SessionProperties sessionProperties;
  private final Clock clock;

  @Transactional
  public DeviceLoginResponse register(DeviceRegisterRequest request) {
    AccountEntity account =
        accounts.createRegisteredAccount(
            request.normalizedEmail(), request.password(), request.zone());
    accountLocks.lockRequired(account.getId());
    Instant now = clock.instant();
    entitlements.resolve(account.getId(), now);
    return bindNewDevice(
        account.getId(), request.installationId(), request.displayName(), request.platform(), now);
  }

  @Transactional
  public DeviceLoginResult login(DeviceLoginRequest request) {
    AccountEntity account = accounts.authenticate(request.normalizedEmail(), request.password());
    accountLocks.lockRequired(account.getId());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.getId(), now);
    DeviceEntity existing =
        devices
            .findByOwnerIdAndInstallationIdAndRevokedAtIsNull(
                account.getId(), request.installationId())
            .orElse(null);
    if (existing != null) {
      requireCredential(existing, request.deviceCredential());
      boolean occupies = occupiesSlot(existing.getId(), now);
      if (DeviceActivationPolicy.mayReuseActiveSlot(true, occupies)) {
        existing.touch(now);
        devices.save(existing);
        return DeviceLoginResult.issued(issueSession(account.getId(), existing, null, now));
      }
      if (!deviceAccess.hasCapacity(account.getId(), membership.limits().activeDevices(), now)) {
        return DeviceLoginResult.limited(limitReached(account.getId(), request, now));
      }
      existing.touch(now);
      devices.save(existing);
      return DeviceLoginResult.issued(issueSession(account.getId(), existing, null, now));
    }
    if (!deviceAccess.hasCapacity(account.getId(), membership.limits().activeDevices(), now)) {
      return DeviceLoginResult.limited(limitReached(account.getId(), request, now));
    }
    return DeviceLoginResult.issued(
        bindNewDevice(
            account.getId(),
            request.installationId(),
            request.displayName(),
            request.platform(),
            now));
  }

  @Transactional
  public DeviceLoginResponse replace(DeviceReplaceRequest request) {
    UUID ownerId = requireSelectionOwner(request.selectionToken());
    accountLocks.lockRequired(ownerId);
    Instant now = clock.instant();
    DeviceSelectionTokenEntity pending = requireUsableSelection(request.selectionToken(), now);
    DeviceEntity selected =
        devices
            .findByIdAndOwnerId(request.deviceId(), pending.getOwnerId())
            .orElseThrow(() -> new BusinessException(ErrorCode.DEVICE_NOT_FOUND));
    if (!selected.active()) {
      throw new BusinessException(ErrorCode.DEVICE_NOT_FOUND);
    }
    revokeDevice(selected, now);
    pending.consume(now);
    selectionTokens.save(pending);
    MembershipSnapshot membership = entitlements.resolve(pending.getOwnerId(), now);
    if (!deviceAccess.hasCapacity(pending.getOwnerId(), membership.limits().activeDevices(), now)) {
      throw new BusinessException(ErrorCode.DEVICE_LIMIT_REACHED);
    }
    DeviceEntity existing =
        devices
            .findByOwnerIdAndInstallationIdAndRevokedAtIsNull(
                pending.getOwnerId(), pending.getInstallationId())
            .orElse(null);
    if (existing != null) {
      existing.touch(now);
      devices.save(existing);
      return issueSession(pending.getOwnerId(), existing, null, now);
    }
    return bindNewDevice(
        pending.getOwnerId(),
        pending.getInstallationId(),
        pending.getDisplayName(),
        pending.getPlatform(),
        now);
  }

  public List<DeviceResponse> list(AccountPrincipal account, String authorization) {
    UUID currentId = currentDeviceId(authorization);
    return devices.findByOwnerIdAndRevokedAtIsNullOrderByRegisteredAtAscIdAsc(account.id()).stream()
        .map(device -> deviceMapper.toResponse(device, device.getId().equals(currentId)))
        .toList();
  }

  @Transactional
  public DeviceResponse update(
      AccountPrincipal account, UUID deviceId, DeviceUpdateRequest request, String authorization) {
    accountLocks.lockRequired(account.id());
    DeviceEntity device = requireOwnedActive(account.id(), deviceId);
    if (request.displayName() != null) {
      if (request.displayName().isBlank()) {
        throw new BusinessException(ErrorCode.VALIDATION_ERROR);
      }
      device.rename(request.displayName());
    }
    if (request.notificationsEnabled() != null) {
      device.changeNotificationsEnabled(request.notificationsEnabled());
    }
    devices.save(device);
    return deviceMapper.toResponse(device, device.getId().equals(currentDeviceId(authorization)));
  }

  @Transactional
  public void remove(AccountPrincipal account, UUID deviceId) {
    accountLocks.lockRequired(account.id());
    DeviceEntity device =
        devices
            .findByIdAndOwnerId(deviceId, account.id())
            .orElseThrow(() -> new BusinessException(ErrorCode.DEVICE_NOT_FOUND));
    if (!device.active()) {
      return;
    }
    revokeDevice(device, clock.instant());
  }

  @Transactional
  public void retain(AccountPrincipal account, DeviceRetainRequest request) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(account.id(), now);
    DeviceEntity retained = requireOwnedActive(account.id(), request.deviceId());
    for (DeviceEntity device :
        devices.findByOwnerIdAndRevokedAtIsNullOrderByRegisteredAtAscIdAsc(account.id())) {
      if (!device.getId().equals(retained.getId()) && occupiesSlot(device.getId(), now)) {
        revokeDevice(device, now);
      }
    }
    if (deviceAccess.exceedsLimit(account.id(), membership.limits().activeDevices(), now)) {
      throw new BusinessException(ErrorCode.DEVICE_SELECTION_REQUIRED);
    }
  }

  @Transactional
  public void touchCurrent(String authorization) {
    UUID deviceId = currentDeviceId(authorization);
    if (deviceId == null) {
      return;
    }
    devices
        .findById(deviceId)
        .ifPresent(
            device -> {
              if (device.touch(clock.instant())) {
                devices.save(device);
              }
            });
  }

  private DeviceLoginResponse bindNewDevice(
      UUID ownerId, UUID installationId, String displayName, DevicePlatform platform, Instant now) {
    String credential = tokens.issue();
    DeviceEntity device =
        devices.save(
            DeviceEntity.register(
                ownerId, installationId, tokens.digest(credential), displayName, platform, now));
    return issueSession(ownerId, device, credential, now);
  }

  private DeviceLoginResponse issueSession(
      UUID ownerId, DeviceEntity device, String credential, Instant now) {
    String token = tokens.issue();
    sessions.save(
        sessionMapper.toEntity(
            ownerId, tokens.digest(token), now.plus(sessionProperties.ttl()), device.getId()));
    return new DeviceLoginResponse(token, device.getId(), credential);
  }

  private DeviceLimitResponse limitReached(UUID ownerId, DeviceLoginRequest request, Instant now) {
    String selection = tokens.issue();
    selectionTokens.save(
        DeviceSelectionTokenEntity.issue(
            ownerId,
            tokens.digest(selection),
            request.installationId(),
            request.displayName(),
            request.platform(),
            now.plus(SELECTION_TTL)));
    List<DeviceResponse> listed =
        devices.findByOwnerIdAndRevokedAtIsNullOrderByRegisteredAtAscIdAsc(ownerId).stream()
            .filter(device -> occupiesSlot(device.getId(), now))
            .map(device -> deviceMapper.toResponse(device, false))
            .toList();
    return new DeviceLimitResponse("DEVICE_LIMIT_REACHED", selection, listed);
  }

  private UUID requireSelectionOwner(String selectionToken) {
    if (!tokens.isWellFormed(selectionToken)) {
      throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }
    return selectionTokens
        .findOwnerIdByTokenDigest(tokens.digest(selectionToken))
        .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
  }

  private DeviceSelectionTokenEntity requireUsableSelection(String selectionToken, Instant now) {
    if (!tokens.isWellFormed(selectionToken)) {
      throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }
    DeviceSelectionTokenEntity pending =
        selectionTokens
            .findByTokenDigest(tokens.digest(selectionToken))
            .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
    if (!pending.usableAt(now)) {
      throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }
    return pending;
  }

  private void requireCredential(DeviceEntity device, String credential) {
    if (credential == null || !tokens.isWellFormed(credential)) {
      throw new BusinessException(ErrorCode.DEVICE_CREDENTIAL_REQUIRED);
    }
    if (!device.credentialMatches(tokens.digest(credential))) {
      throw new BusinessException(ErrorCode.UNAUTHORIZED);
    }
  }

  private DeviceEntity requireOwnedActive(UUID ownerId, UUID deviceId) {
    DeviceEntity device =
        devices
            .findByIdAndOwnerId(deviceId, ownerId)
            .orElseThrow(() -> new BusinessException(ErrorCode.DEVICE_NOT_FOUND));
    if (!device.active()) {
      throw new BusinessException(ErrorCode.DEVICE_NOT_FOUND);
    }
    return device;
  }

  private void revokeDevice(DeviceEntity device, Instant now) {
    device.revoke(now);
    devices.save(device);
    sessions.deleteByOwnerIdAndDeviceId(device.getOwnerId(), device.getId());
  }

  private UUID currentDeviceId(String authorization) {
    if (authorization == null || !authorization.startsWith("Bearer ")) {
      return null;
    }
    String token = authorization.substring(7);
    if (!tokens.isWellFormed(token)) {
      return null;
    }
    return sessions
        .findByTokenDigest(tokens.digest(token))
        .map(session -> session.getDeviceId())
        .orElse(null);
  }

  private boolean occupiesSlot(UUID deviceId, Instant now) {
    return sessions.existsByDeviceIdAndExpiresAtAfter(deviceId, now);
  }
}
