package life.awordlater.performance;

import java.util.UUID;

final class FixtureIds {

  static final UUID EXTRA_PREMIUM_OWNER = UUID.fromString("10000000-0000-4000-8000-00000000ffff");

  private FixtureIds() {}

  static UUID ordinaryOwner(int accountNo) {
    return UUID.fromString("10000000-0000-4000-8000-" + String.format("%012x", accountNo));
  }

  static UUID seededClientPlanId(int accountNo) {
    return UUID.fromString("41000000-0000-4000-8000-" + String.format("%012x", accountNo));
  }
}
