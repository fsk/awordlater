package life.awordlater.usage;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import life.awordlater.account.entity.AccountEntity;
import life.awordlater.account.repository.AccountRepository;
import life.awordlater.shared.security.AccountPrincipal;
import life.awordlater.word.entity.WordEntity;
import life.awordlater.word.repository.WordRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

public final class QuotaFixtures {

  private QuotaFixtures() {}

  public static AccountPrincipal createAccount(
      TransactionTemplate transactions, AccountRepository accounts, String zone, boolean premium) {
    return createAccount(transactions, accounts, null, zone, premium);
  }

  public static AccountPrincipal createAccount(
      TransactionTemplate transactions,
      AccountRepository accounts,
      JdbcTemplate jdbc,
      String zone,
      boolean premium) {
    UUID id =
        transactions.execute(
            status ->
                accounts
                    .save(
                        AccountEntity.builder()
                            .email(UUID.randomUUID() + "@example.org")
                            .passwordHash("hash")
                            .timeZone(zone)
                            .build())
                    .getId());
    if (premium) {
      if (jdbc == null) {
        throw new IllegalArgumentException("premium fixtures require JDBC coverage inserts");
      }
      MembershipFixtures.grantMonthlyPremium(jdbc, id);
    }
    return new AccountPrincipal(id, ZoneId.of(zone));
  }

  public static void createWord(
      TransactionTemplate transactions, WordRepository words, UUID ownerId) {
    transactions.executeWithoutResult(
        status ->
            words.save(
                WordEntity.builder()
                    .ownerId(ownerId)
                    .word("Eventually")
                    .language(null)
                    .meanings(List.of("Sonunda"))
                    .synonyms(null)
                    .build()));
  }

  public static void seedUsage(
      JdbcTemplate jdbc, UUID ownerId, LocalDate day, int additions, int reminders) {
    jdbc.update(
        """
        insert into usage_daily(
            id, owner_id, usage_date, addition_count, reminder_count, created_at, updated_at
        ) values (gen_random_uuid(), ?, ?, ?, ?, now(), now())
        """,
        ownerId,
        day,
        additions,
        reminders);
  }

  public static int additionCount(JdbcTemplate jdbc, UUID ownerId, LocalDate day) {
    Integer value =
        jdbc.query(
            """
            select addition_count from usage_daily
            where owner_id = ? and usage_date = ?
            """,
            rs -> rs.next() ? rs.getInt(1) : 0,
            ownerId,
            day);
    return value == null ? 0 : value;
  }

  public static int reminderCount(JdbcTemplate jdbc, UUID ownerId, LocalDate day) {
    Integer value =
        jdbc.query(
            """
            select reminder_count from usage_daily
            where owner_id = ? and usage_date = ?
            """,
            rs -> rs.next() ? rs.getInt(1) : 0,
            ownerId,
            day);
    return value == null ? 0 : value;
  }
}
