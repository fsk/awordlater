package life.awordlater.plan.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.plan.dto.request.PlanRequest;
import life.awordlater.plan.dto.response.ReminderEventResponse;
import life.awordlater.plan.entity.PlanEntity;
import life.awordlater.plan.mapper.PlanMapper;
import life.awordlater.plan.repository.PlanRepository;
import life.awordlater.shared.configuration.properties.PlanProperties;
import life.awordlater.shared.exception.BusinessException;
import life.awordlater.shared.exception.ErrorCode;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.usage.service.UsageService;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PlanService {

  private final AccountRepository accounts;
  private final PlanRepository plans;
  private final WordRepository words;
  private final UsageService usage;
  private final PlanMapper planMapper;
  private final ReminderPlanner planner;
  private final Clock clock;
  private final PlanProperties planProperties;

  @Transactional
  public List<ReminderEventResponse> createOrReplay(
      AccountPrincipal account, UUID clientPlanId, PlanRequest body) {
    accounts
        .findByIdForUpdate(account.id())
        .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
    Instant startAt = body.start().truncatedTo(ChronoUnit.MICROS);
    var previous = plans.findByOwnerIdAndClientPlanId(account.id(), clientPlanId);
    if (previous.isPresent()) {
      return replay(previous.get(), startAt, body);
    }
    if (!isSchedulable(body, clock.instant())) {
      throw new BusinessException(ErrorCode.VALIDATION_ERROR);
    }
    List<UUID> wordIds = words.findByOwnerId(account.id()).stream().map(WordEntity::getId).toList();
    if (wordIds.isEmpty()) {
      throw new BusinessException(ErrorCode.CONFLICT);
    }
    ReminderPlanner.Schedule schedule =
        planner.plan(startAt, body.minutes(), body.count(), wordIds, account.zone());
    schedule.remindersByDay().forEach((day, count) -> usage.charge(account, day, 0, count));
    PlanEntity plan =
        PlanEntity.builder()
            .ownerId(account.id())
            .clientPlanId(clientPlanId)
            .startAt(startAt)
            .minutes(body.minutes())
            .reminderCount(body.count())
            .build();
    List<ReminderPlanner.ScheduledReminder> events = schedule.events();
    for (int index = 0; index < events.size(); index++) {
      ReminderPlanner.ScheduledReminder event = events.get(index);
      plan.addEvent(event.wordId(), event.at().truncatedTo(ChronoUnit.MICROS), index);
    }
    return planMapper.toResponses(plans.saveAndFlush(plan).getEvents());
  }

  private List<ReminderEventResponse> replay(
      PlanEntity existing, Instant startAt, PlanRequest body) {
    if (!existing.matchesRequest(startAt, body.minutes(), body.count())) {
      throw new BusinessException(ErrorCode.CONFLICT);
    }
    return planMapper.toResponses(existing.getEvents());
  }

  private boolean isSchedulable(PlanRequest body, Instant now) {
    return !body.start().isBefore(now.minus(planProperties.startGrace()))
        && !body.start().isAfter(now.plus(planProperties.startHorizon()))
        && body.count() <= body.minutes()
        && body.minutes() <= planProperties.maxMinutes();
  }
}
