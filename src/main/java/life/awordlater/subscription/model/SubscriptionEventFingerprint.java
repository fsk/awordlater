package life.awordlater.subscription.model;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

public final class SubscriptionEventFingerprint {

  public static final int LENGTH = 64;

  private static final Pattern FORMAT = Pattern.compile("^[0-9a-f]{64}$");

  private SubscriptionEventFingerprint() {}

  public static boolean isValid(String fingerprint) {
    return fingerprint != null && FORMAT.matcher(fingerprint).matches();
  }

  public static String requireValid(String fingerprint) {
    if (!isValid(fingerprint)) {
      throw new IllegalArgumentException(
          "event fingerprint must be 64 lowercase hexadecimal characters");
    }
    return fingerprint;
  }

  public static String sha256(
      SubscriptionProvider provider,
      String providerEventId,
      String providerSubscriptionId,
      String providerTransactionId,
      SubscriptionEventType eventType,
      SubscriptionPlan plan,
      Instant occurredAt,
      Instant periodStart,
      Instant periodEnd,
      BigDecimal amount,
      String currency) {
    Objects.requireNonNull(provider, "provider");
    Objects.requireNonNull(eventType, "eventType");
    Objects.requireNonNull(occurredAt, "occurredAt");
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      writeRequired(digest, provider.name());
      writeNullable(digest, ProviderIdentifier.optional(providerEventId, "provider event id"));
      writeNullable(
          digest, ProviderIdentifier.optional(providerSubscriptionId, "provider subscription id"));
      writeNullable(
          digest, ProviderIdentifier.optional(providerTransactionId, "provider transaction id"));
      writeRequired(digest, eventType.name());
      writeNullable(digest, plan == null ? null : plan.name());
      writeRequired(digest, canonicalInstant(occurredAt));
      writeNullable(digest, periodStart == null ? null : canonicalInstant(periodStart));
      writeNullable(digest, periodEnd == null ? null : canonicalInstant(periodEnd));
      writeNullable(digest, SubscriptionMoney.canonical(amount));
      writeNullable(digest, currency);
      return HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 is required", exception);
    }
  }

  private static String canonicalInstant(Instant instant) {
    return instant.truncatedTo(ChronoUnit.MICROS).toString();
  }

  private static void writeRequired(MessageDigest digest, String value) {
    writeNullable(digest, Objects.requireNonNull(value, "canonical field"));
  }

  private static void writeNullable(MessageDigest digest, String value) {
    if (value == null) {
      digest.update((byte) 0);
      return;
    }
    digest.update((byte) 1);
    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
    digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
    digest.update(bytes);
  }
}
