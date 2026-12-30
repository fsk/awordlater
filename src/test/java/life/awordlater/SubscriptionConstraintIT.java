package life.awordlater;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import life.awordlater.shared.exception.PersistenceExceptionClassifier;
import life.awordlater.shared.exception.PersistenceFailure;
import life.awordlater.subscription.SubscriptionPersistenceSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest
@Testcontainers
class SubscriptionConstraintIT {

  @Container @ServiceConnection
  static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17");

  @Autowired JdbcTemplate jdbc;
  @Autowired PersistenceExceptionClassifier classifier;

  private UUID ownerId;

  @BeforeEach
  void createOwner() {
    ownerId = UUID.randomUUID();
    SubscriptionPersistenceSupport.insertAccount(jdbc, ownerId);
  }

  @Test
  void rejectsInvalidPlanStatusAndProvider() {
    assertConstraint(
        () -> insertSubscription("WEEKLY", "ACTIVE", "MOCK", true, false),
        "23514",
        "ck_subscriptions_plan");
    assertConstraint(
        () -> insertSubscription("MONTHLY", "CANCELLED", "MOCK", true, false),
        "23514",
        "ck_subscriptions_status");
    assertConstraint(
        () -> insertSubscription("MONTHLY", "ACTIVE", "LEGACY", true, false),
        "23514",
        "ck_subscriptions_provider");
  }

  @Test
  void rejectsInvalidRecurringAndLifetimeRows() {
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscriptions(
                    id, owner_id, plan, status, provider, started_at, expires_at,
                    auto_renew_enabled, created_at, updated_at, version)
                values (?, ?, 'MONTHLY', 'ACTIVE', 'MOCK', ?, ?, true, ?, ?, 0)
                """,
                UUID.randomUUID(),
                ownerId,
                ts("2026-02-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z")),
        "23514",
        "ck_subscriptions_recurring_period");
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscriptions(
                    id, owner_id, plan, status, provider, started_at, expires_at,
                    auto_renew_enabled, created_at, updated_at, version)
                values (?, ?, 'LIFETIME', 'ACTIVE', 'MOCK', ?, ?, false, ?, ?, 0)
                """,
                UUID.randomUUID(),
                ownerId,
                ts("2026-01-01T12:00:00Z"),
                ts("2026-02-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z")),
        "23514",
        "ck_subscriptions_lifetime");
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscriptions(
                    id, owner_id, plan, status, provider, started_at,
                    auto_renew_enabled, created_at, updated_at, version)
                values (?, ?, 'LIFETIME', 'ACTIVE', 'MOCK', ?, true, ?, ?, 0)
                """,
                UUID.randomUUID(),
                ownerId,
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z")),
        "23514",
        "ck_subscriptions_lifetime");
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscriptions(
                    id, owner_id, plan, status, provider, started_at, auto_renew_enabled,
                    grace_period_until, created_at, updated_at, version)
                values (?, ?, 'LIFETIME', 'ACTIVE', 'MOCK', ?, false, ?, ?, ?, 0)
                """,
                UUID.randomUUID(),
                ownerId,
                ts("2026-01-01T12:00:00Z"),
                ts("2026-02-04T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z")),
        "23514",
        "ck_subscriptions_grace_bounds");
  }

  @Test
  void rejectsInvalidGraceAndPendingPlanIncludingNulls() {
    UUID subscriptionId =
        SubscriptionPersistenceSupport.insertMonthly(jdbc, ownerId, "ACTIVE", "grace-" + ownerId);
    assertConstraint(
        () ->
            jdbc.update(
                "update subscriptions set status = 'GRACE_PERIOD', grace_period_until = null where id = ?",
                subscriptionId),
        "23514",
        "ck_subscriptions_grace_status");
    assertConstraint(
        () ->
            jdbc.update(
                """
                update subscriptions
                set status = 'GRACE_PERIOD', grace_period_until = expires_at
                where id = ?
                """,
                subscriptionId),
        "23514",
        "ck_subscriptions_grace_bounds");
    assertConstraint(
        () ->
            jdbc.update(
                """
                update subscriptions
                set pending_plan = 'MONTHLY', pending_plan_effective_at = expires_at
                where id = ?
                """,
                subscriptionId),
        "23514",
        "ck_subscriptions_pending_plan");
    assertConstraint(
        () ->
            jdbc.update(
                "update subscriptions set pending_plan = 'YEARLY' where id = ?", subscriptionId),
        "23514",
        "ck_subscriptions_pending_plan");
  }

  @Test
  void rejectsDuplicateProviderSubscriptionIdentityAndOccupyingConflicts() {
    SubscriptionPersistenceSupport.insertMonthly(jdbc, ownerId, "ACTIVE", "shared-sub");
    UUID otherOwner = UUID.randomUUID();
    SubscriptionPersistenceSupport.insertAccount(jdbc, otherOwner);
    assertConstraint(
        () ->
            SubscriptionPersistenceSupport.insertMonthly(jdbc, otherOwner, "ACTIVE", "shared-sub"),
        "23505",
        "uq_subscriptions_provider_subscription");
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscriptions(
                    id, owner_id, plan, status, provider, provider_subscription_id,
                    started_at, expires_at, auto_renew_enabled, grace_period_until,
                    created_at, updated_at, version)
                values (?, ?, 'MONTHLY', 'GRACE_PERIOD', 'MOCK', ?, ?, ?, true, ?, ?, ?, 0)
                """,
                UUID.randomUUID(),
                ownerId,
                "other-sub",
                ts("2026-01-01T12:00:00Z"),
                ts("2026-02-01T12:00:00Z"),
                ts("2026-02-04T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z")),
        "23505",
        "uq_subscriptions_owner_occupying");
  }

  @Test
  void allowsHistoricalRowsPendingAndIndependentOwners() {
    SubscriptionPersistenceSupport.insertMonthly(jdbc, ownerId, "EXPIRED", "expired-" + ownerId);
    SubscriptionPersistenceSupport.insertMonthly(jdbc, ownerId, "SUPERSEDED", "super-" + ownerId);
    SubscriptionPersistenceSupport.insertMonthly(jdbc, ownerId, "PENDING", "pending-" + ownerId);
    SubscriptionPersistenceSupport.insertMonthly(jdbc, ownerId, "ACTIVE", "active-" + ownerId);

    UUID otherOwner = UUID.randomUUID();
    SubscriptionPersistenceSupport.insertAccount(jdbc, otherOwner);
    SubscriptionPersistenceSupport.insertMonthly(
        jdbc, otherOwner, "ACTIVE", "active-" + otherOwner);

    Integer occupying =
        jdbc.queryForObject(
            """
            select count(*) from subscriptions
            where owner_id = ? and status in ('ACTIVE', 'GRACE_PERIOD')
            """,
            Integer.class,
            ownerId);
    assertThat(occupying).isEqualTo(1);

    UUID graceOwner = UUID.randomUUID();
    SubscriptionPersistenceSupport.insertAccount(jdbc, graceOwner);
    jdbc.update(
        """
        insert into subscriptions(
            id, owner_id, plan, status, provider, provider_subscription_id,
            started_at, expires_at, auto_renew_enabled, grace_period_until,
            created_at, updated_at, version)
        values (?, ?, 'MONTHLY', 'GRACE_PERIOD', 'MOCK', ?, ?, ?, true, ?, ?, ?, 0)
        """,
        UUID.randomUUID(),
        graceOwner,
        "grace-a-" + graceOwner,
        ts("2026-01-01T12:00:00Z"),
        ts("2026-02-01T12:00:00Z"),
        ts("2026-02-04T12:00:00Z"),
        ts("2026-01-01T12:00:00Z"),
        ts("2026-01-01T12:00:00Z"));
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscriptions(
                    id, owner_id, plan, status, provider, provider_subscription_id,
                    started_at, expires_at, auto_renew_enabled, grace_period_until,
                    created_at, updated_at, version)
                values (?, ?, 'MONTHLY', 'GRACE_PERIOD', 'MOCK', ?, ?, ?, true, ?, ?, ?, 0)
                """,
                UUID.randomUUID(),
                graceOwner,
                "grace-b-" + graceOwner,
                ts("2026-01-01T12:00:00Z"),
                ts("2026-02-01T12:00:00Z"),
                ts("2026-02-04T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z")),
        "23505",
        "uq_subscriptions_owner_occupying");
  }

  @Test
  void rejectsTerminalAutoRenewLifetimeStatusAndPaddedIdentifiers() {
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscriptions(
                    id, owner_id, plan, status, provider, started_at, expires_at,
                    auto_renew_enabled, created_at, updated_at, version)
                values (?, ?, 'MONTHLY', 'EXPIRED', 'MOCK', ?, ?, true, ?, ?, 0)
                """,
                UUID.randomUUID(),
                ownerId,
                ts("2026-01-01T12:00:00Z"),
                ts("2026-02-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z")),
        "23514",
        "ck_subscriptions_terminal_auto_renew");
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscriptions(
                    id, owner_id, plan, status, provider, started_at, expires_at,
                    auto_renew_enabled, revoked_at, created_at, updated_at, version)
                values (?, ?, 'MONTHLY', 'REVOKED', 'MOCK', ?, ?, true, ?, ?, ?, 0)
                """,
                UUID.randomUUID(),
                ownerId,
                ts("2026-01-01T12:00:00Z"),
                ts("2026-02-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z")),
        "23514",
        "ck_subscriptions_terminal_auto_renew");
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscriptions(
                    id, owner_id, plan, status, provider, started_at, expires_at,
                    auto_renew_enabled, refunded_at, created_at, updated_at, version)
                values (?, ?, 'MONTHLY', 'REFUNDED', 'MOCK', ?, ?, true, ?, ?, ?, 0)
                """,
                UUID.randomUUID(),
                ownerId,
                ts("2026-01-01T12:00:00Z"),
                ts("2026-02-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z")),
        "23514",
        "ck_subscriptions_terminal_auto_renew");
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscriptions(
                    id, owner_id, plan, status, provider, started_at, expires_at,
                    auto_renew_enabled, created_at, updated_at, version)
                values (?, ?, 'MONTHLY', 'SUPERSEDED', 'MOCK', ?, ?, true, ?, ?, 0)
                """,
                UUID.randomUUID(),
                ownerId,
                ts("2026-01-01T12:00:00Z"),
                ts("2026-02-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z")),
        "23514",
        "ck_subscriptions_superseded");
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscriptions(
                    id, owner_id, plan, status, provider, started_at,
                    auto_renew_enabled, created_at, updated_at, version)
                values (?, ?, 'LIFETIME', 'EXPIRED', 'MOCK', ?, false, ?, ?, 0)
                """,
                UUID.randomUUID(),
                ownerId,
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z")),
        "23514",
        "ck_subscriptions_lifetime_status");
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscriptions(
                    id, owner_id, plan, status, provider, started_at,
                    auto_renew_enabled, created_at, updated_at, version)
                values (?, ?, 'LIFETIME', 'PENDING', 'MOCK', ?, false, ?, ?, 0)
                """,
                UUID.randomUUID(),
                ownerId,
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z")),
        "23514",
        "ck_subscriptions_lifetime_status");
    assertConstraint(
        () ->
            jdbc.update(
                """
                insert into subscriptions(
                    id, owner_id, plan, status, provider, provider_subscription_id,
                    started_at, expires_at, auto_renew_enabled, created_at, updated_at, version)
                values (?, ?, 'MONTHLY', 'ACTIVE', 'MOCK', ' padded', ?, ?, true, ?, ?, 0)
                """,
                UUID.randomUUID(),
                ownerId,
                ts("2026-01-01T12:00:00Z"),
                ts("2026-02-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z"),
                ts("2026-01-01T12:00:00Z")),
        "23514",
        "ck_subscriptions_provider_subscription_id");
    jdbc.update(
        """
        insert into subscriptions(
            id, owner_id, plan, status, provider, started_at, expires_at,
            auto_renew_enabled, cancelled_at, created_at, updated_at, version)
        values (?, ?, 'MONTHLY', 'EXPIRED', 'MOCK', ?, ?, false, ?, ?, ?, 0)
        """,
        UUID.randomUUID(),
        ownerId,
        ts("2026-01-01T12:00:00Z"),
        ts("2026-02-01T12:00:00Z"),
        ts("2026-01-15T12:00:00Z"),
        ts("2026-01-01T12:00:00Z"),
        ts("2026-01-01T12:00:00Z"));
  }

  @Test
  void rejectsMissingAccountAndRestrictsAccountDeletion() {
    assertConstraint(
        () ->
            SubscriptionPersistenceSupport.insertMonthly(
                jdbc, UUID.randomUUID(), "ACTIVE", "missing-account"),
        "23503",
        "fk_subscriptions_owner");
    SubscriptionPersistenceSupport.insertMonthly(jdbc, ownerId, "ACTIVE", "keep-" + ownerId);
    assertConstraint(
        () -> jdbc.update("delete from accounts where id = ?", ownerId),
        "23503",
        "fk_subscriptions_owner");

    UUID unusedOwner = UUID.randomUUID();
    SubscriptionPersistenceSupport.insertAccount(jdbc, unusedOwner);
    assertThat(jdbc.update("delete from accounts where id = ?", unusedOwner)).isEqualTo(1);
  }

  private void insertSubscription(
      String plan, String status, String provider, boolean autoRenew, boolean lifetime) {
    jdbc.update(
        """
        insert into subscriptions(
            id, owner_id, plan, status, provider, started_at, expires_at,
            auto_renew_enabled, created_at, updated_at, version)
        values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
        """,
        UUID.randomUUID(),
        ownerId,
        plan,
        status,
        provider,
        ts("2026-01-01T12:00:00Z"),
        lifetime ? null : ts("2026-02-01T12:00:00Z"),
        autoRenew,
        ts("2026-01-01T12:00:00Z"),
        ts("2026-01-01T12:00:00Z"));
  }

  private void assertConstraint(Runnable action, String sqlState, String constraint) {
    assertThatThrownBy(action::run)
        .isInstanceOf(DataIntegrityViolationException.class)
        .satisfies(
            exception -> {
              PersistenceFailure failure = classifier.classify(exception);
              assertThat(failure.sqlState()).isEqualTo(sqlState);
              assertThat(failure.constraintName()).isEqualTo(constraint);
            });
  }

  private static java.sql.Timestamp ts(String instant) {
    return java.sql.Timestamp.from(java.time.Instant.parse(instant));
  }
}
