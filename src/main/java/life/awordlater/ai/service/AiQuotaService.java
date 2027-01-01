package life.awordlater.ai.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import life.awordlater.account.service.AccountLockService;
import life.awordlater.ai.configuration.AiProperties;
import life.awordlater.ai.metrics.AiMetrics;
import life.awordlater.ai.model.AiUsageSnapshot;
import life.awordlater.ai.repository.AiQuotaRepository;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.subscription.model.MembershipEvaluation;
import life.awordlater.subscription.model.UsageLimit;
import life.awordlater.subscription.service.EntitlementService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AiQuotaService {

  private final AccountLockService accountLocks;
  private final EntitlementService entitlements;
  private final AiQuotaRepository quotas;
  private final AiProperties properties;
  private final AiMetrics metrics;
  private final Clock clock;

  public AiQuotaService(
      AccountLockService accountLocks,
      EntitlementService entitlements,
      AiQuotaRepository quotas,
      AiProperties properties,
      AiMetrics metrics,
      Clock clock) {
    this.accountLocks = accountLocks;
    this.entitlements = entitlements;
    this.quotas = quotas;
    this.properties = properties;
    this.metrics = metrics;
    this.clock = clock;
  }

  @Transactional(readOnly = true)
  public AiUsageSnapshot current(AccountPrincipal account) {
    Instant now = clock.instant();
    MembershipEvaluation evaluation = entitlements.evaluate(account.id(), now);
    LocalDate day = LocalDate.ofInstant(now, account.zone());
    int limit = finiteLimit(evaluation);
    int used = quotas.successfulCount(account.id(), day);
    int reserved = quotas.activeReservations(account.id(), day, now);
    int remaining = Math.max(0, limit - used - reserved);
    return new AiUsageSnapshot(day, account.zone().getId(), limit, used, remaining, reserved);
  }

  @Transactional
  public Reservation reserve(AccountPrincipal account, UUID attemptId) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    MembershipEvaluation evaluation = entitlements.evaluate(account.id(), now);
    evaluation.requireOwner(account.id());
    requirePremium(evaluation);
    LocalDate day = LocalDate.ofInstant(evaluation.evaluatedAt(), account.zone());
    quotas.expireStale(account.id(), now);
    int limit = finiteLimit(evaluation);
    int used = quotas.successfulCount(account.id(), day);
    int reserved = quotas.activeReservations(account.id(), day, now);
    if (used + reserved >= limit) {
      metrics.quotaExhausted();
      throw new BusinessException(ErrorCode.AI_DAILY_LIMIT_EXCEEDED);
    }
    if (quotas.failedAttempts(account.id(), day) >= properties.operationalAttemptLimit()) {
      throw new BusinessException(ErrorCode.AI_PROVIDER_UNAVAILABLE);
    }
    UUID reservationId =
        quotas.reserve(
            account.id(), day, attemptId, now, now.plus(properties.reservationExpiration()));
    metrics.quotaReserved();
    return new Reservation(reservationId, attemptId, day);
  }

  @Transactional
  public void consume(AccountPrincipal account, Reservation reservation) {
    accountLocks.lockRequired(account.id());
    Instant now = clock.instant();
    if (!quotas.consume(reservation.id(), account.id(), reservation.attemptId(), now)) {
      throw new BusinessException(ErrorCode.CONFLICT);
    }
    metrics.quotaConsumed();
  }

  @Transactional
  public boolean renew(AccountPrincipal account, Reservation reservation) {
    Instant now = clock.instant();
    return quotas.extend(
        reservation.id(),
        account.id(),
        reservation.attemptId(),
        now,
        now.plus(properties.reservationExpiration()));
  }

  @Transactional
  public void release(AccountPrincipal account, Reservation reservation) {
    quotas.release(reservation.id(), account.id(), reservation.attemptId(), clock.instant());
    metrics.quotaReleased();
  }

  private void requirePremium(MembershipEvaluation evaluation) {
    if (!evaluation
        .membership()
        .hasFeature(life.awordlater.subscription.model.Feature.AI_WORD_COMPLETION)) {
      throw new BusinessException(ErrorCode.AI_PREMIUM_REQUIRED);
    }
  }

  private int finiteLimit(MembershipEvaluation evaluation) {
    UsageLimit limit = evaluation.membership().limits().dailyAiGenerations();
    if (limit.isUnlimited() || limit.finiteValue() < 1) {
      return 0;
    }
    return (int) limit.finiteValue();
  }

  public record Reservation(UUID id, UUID attemptId, LocalDate usageDate) {}
}
