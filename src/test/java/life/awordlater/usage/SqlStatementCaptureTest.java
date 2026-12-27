package life.awordlater.usage;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SqlStatementCaptureTest {

  @Test
  void writeLocksIncludeForUpdateAndForNoKeyUpdate() {
    assertThat(
            SqlStatementCapture.isAccountWriteLock(
                "select ae1_0.id from accounts ae1_0 where ae1_0.id=? for update"))
        .isTrue();
    assertThat(
            SqlStatementCapture.isAccountWriteLock(
                "SELECT ae1_0.id FROM accounts ae1_0 WHERE ae1_0.id=? FOR NO KEY UPDATE"))
        .isTrue();
    assertThat(
            SqlStatementCapture.isAccountWriteLock(
                "select ae1_0.id\nfrom accounts ae1_0\nwhere ae1_0.id=?\nfor   no   key   update"))
        .isTrue();
  }

  @Test
  void readLocksDoNotCountAsWriteLocks() {
    String share = "select ae1_0.id from accounts ae1_0 where ae1_0.id=? for share";
    String keyShare = "select ae1_0.id from accounts ae1_0 where ae1_0.id=? for key share";

    assertThat(SqlStatementCapture.isAccountReadLock(share)).isTrue();
    assertThat(SqlStatementCapture.isAccountReadLock(keyShare)).isTrue();
    assertThat(SqlStatementCapture.isAccountWriteLock(share)).isFalse();
    assertThat(SqlStatementCapture.isAccountWriteLock(keyShare)).isFalse();
  }

  @Test
  void unlockedAccountSelectsAreCountedSeparately() {
    String select = "select ae1_0.id from accounts ae1_0 where ae1_0.id=?";
    assertThat(SqlStatementCapture.isAccountSelect(select)).isTrue();
    assertThat(SqlStatementCapture.isAccountWriteLock(select)).isFalse();
    assertThat(SqlStatementCapture.isAccountReadLock(select)).isFalse();
  }

  @Test
  void unrelatedTablesAreIgnored() {
    assertThat(
            SqlStatementCapture.isAccountWriteLock(
                "select we1_0.id from words we1_0 where we1_0.owner_id=? for update"))
        .isFalse();
    assertThat(SqlStatementCapture.isAccountSelect("insert into accounts (id) values (?)"))
        .isFalse();
  }
}
