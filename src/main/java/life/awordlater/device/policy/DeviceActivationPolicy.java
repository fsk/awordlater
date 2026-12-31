package life.awordlater.device.policy;

public final class DeviceActivationPolicy {

  private DeviceActivationPolicy() {}

  public static boolean mayReuseActiveSlot(boolean registered, boolean occupiesSlot) {
    return registered && occupiesSlot;
  }

  public static boolean mayReactivateInactive(
      boolean registered, boolean occupiesSlot, boolean capacity) {
    return registered && !occupiesSlot && capacity;
  }

  public static boolean requiresSelection(boolean occupiesSlot, boolean capacity) {
    return !occupiesSlot && !capacity;
  }
}
