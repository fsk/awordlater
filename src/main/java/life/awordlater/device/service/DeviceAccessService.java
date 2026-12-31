package life.awordlater.device.service;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import life.awordlater.device.repository.DeviceRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.subscription.model.MembershipSnapshot;
import life.awordlater.subscription.model.UsageLimit;
import life.awordlater.subscription.service.EntitlementService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class DeviceAccessService {

  private final DeviceRepository devices;
  private final EntitlementService entitlements;
  private final Clock clock;

  @Transactional(readOnly = true)
  public void requireOrdinaryAccess(UUID ownerId) {
    Instant now = clock.instant();
    MembershipSnapshot membership = entitlements.resolve(ownerId, now);
    if (exceedsLimit(ownerId, membership.limits().activeDevices(), now)) {
      throw new BusinessException(ErrorCode.DEVICE_SELECTION_REQUIRED);
    }
  }

  public boolean exceedsLimit(UUID ownerId, UsageLimit limit, Instant now) {
    if (limit.isUnlimited()) {
      return false;
    }
    return devices.countActiveSlots(ownerId, now) > limit.finiteValue();
  }

  public boolean hasCapacity(UUID ownerId, UsageLimit limit, Instant now) {
    if (limit.isUnlimited()) {
      return true;
    }
    return devices.countActiveSlots(ownerId, now) < limit.finiteValue();
  }
}
