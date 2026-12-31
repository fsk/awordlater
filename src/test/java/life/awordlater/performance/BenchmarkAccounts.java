package life.awordlater.performance;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import life.awordlater.shared.security.AccountPrincipal;
import org.springframework.jdbc.core.JdbcTemplate;

final class BenchmarkAccounts {

  private final JdbcTemplate jdbc;

  BenchmarkAccounts(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  FixtureAccount ordinary(DatasetSpec spec, int accountNo) {
    if (accountNo < 1 || accountNo > spec.ordinaryAccounts) {
      throw new IllegalArgumentException("ordinary account out of range: " + accountNo);
    }
    return load(
        spec, FixtureIds.ordinaryOwner(accountNo), spec.wordsPerOrdinaryAccount, "ordinary");
  }

  FixtureAccount extraPremium(DatasetSpec spec) {
    if (!spec.hasExtraPremiumDictionary()) {
      throw new IllegalStateException(spec.id + " has no extra premium dictionary");
    }
    return load(spec, FixtureIds.EXTRA_PREMIUM_OWNER, spec.extraPremiumWords, "extra-premium");
  }

  FixtureAccount dictionary(DatasetSpec spec, int expectedWords) {
    if (spec.hasExtraPremiumDictionary() && spec.extraPremiumWords == expectedWords) {
      return extraPremium(spec);
    }
    if (spec.wordsPerOrdinaryAccount == expectedWords) {
      return firstPremiumOrdinary(spec);
    }
    throw new IllegalStateException(
        spec.id + " has no fixture dictionary of size " + expectedWords);
  }

  FixtureAccount firstPremiumOrdinary(DatasetSpec spec) {
    for (int accountNo = 1; accountNo <= spec.ordinaryAccounts; accountNo++) {
      FixtureAccount account = ordinary(spec, accountNo);
      if (account.premium()) {
        return account;
      }
    }
    throw new IllegalStateException(spec.id + " has no premium ordinary account");
  }

  List<FixtureAccount> premiumOrdinaryAccounts(DatasetSpec spec, int limit) {
    List<FixtureAccount> selected = new ArrayList<>();
    for (int accountNo = 1;
        accountNo <= spec.ordinaryAccounts && selected.size() < limit;
        accountNo++) {
      FixtureAccount account = ordinary(spec, accountNo);
      if (account.premium()) {
        selected.add(account);
      }
    }
    if (selected.size() < limit) {
      throw new IllegalStateException(
          spec.id + " has only " + selected.size() + " premium ordinary accounts");
    }
    return selected;
  }

  FixtureAccount requireDictionarySize(FixtureAccount account, int expectedWords) {
    int actual = dictionarySize(account.id());
    if (actual != expectedWords) {
      throw new IllegalStateException(
          "dictionary size mismatch for "
              + account.id()
              + ": expected "
              + expectedWords
              + " but found "
              + actual);
    }
    return account;
  }

  boolean hasPaidCoverage(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            """
            select count(*)
            from subscriptions s
            join subscription_transactions payment on payment.subscription_id = s.id
            where s.owner_id = ?
              and s.status in ('ACTIVE', 'GRACE_PERIOD')
              and payment.status = 'APPLIED'
              and payment.event_type in ('PURCHASE_SUCCEEDED', 'RENEWAL_SUCCEEDED', 'LIFETIME_ACTIVATED')
            """,
            Integer.class,
            ownerId);
    return count != null && count > 0;
  }

  int dictionarySize(UUID ownerId) {
    Integer count =
        jdbc.queryForObject(
            "select count(*) from words where owner_id = ?", Integer.class, ownerId);
    return count == null ? 0 : count;
  }

  private FixtureAccount load(DatasetSpec spec, UUID ownerId, int expectedWords, String role) {
    Map<String, Object> row =
        jdbc.queryForMap("select time_zone from accounts where id = ?", ownerId);
    boolean premium = hasPaidCoverage(ownerId);
    ZoneId zone = ZoneId.of(String.valueOf(row.get("time_zone")));
    int actualWords = dictionarySize(ownerId);
    if (actualWords != expectedWords) {
      throw new IllegalStateException(
          spec.id
              + " "
              + role
              + " dictionary size mismatch: expected "
              + expectedWords
              + " but found "
              + actualWords);
    }
    return new FixtureAccount(
        spec.id, role, ownerId, zone, premium, actualWords, new AccountPrincipal(ownerId, zone));
  }

  record FixtureAccount(
      String dataset,
      String role,
      UUID id,
      ZoneId zone,
      boolean premium,
      int dictionarySize,
      AccountPrincipal principal) {

    String accountType() {
      return premium ? "premium" : "free";
    }
  }
}
