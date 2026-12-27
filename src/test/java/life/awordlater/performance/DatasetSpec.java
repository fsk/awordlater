package life.awordlater.performance;

enum DatasetSpec {
  SMALL("small", 10, 100, 0),
  MEDIUM("medium", 100, 100, 0),
  LARGE("large", 100, 1_000, 0),
  VERY_LARGE("very-large", 1_000, 1_000, 0),
  HEAVY_PREMIUM("heavy-premium", 10, 100, 100_000);

  final String id;
  final int ordinaryAccounts;
  final int wordsPerOrdinaryAccount;
  final int heavyPremiumWords;

  DatasetSpec(String id, int ordinaryAccounts, int wordsPerOrdinaryAccount, int heavyPremiumWords) {
    this.id = id;
    this.ordinaryAccounts = ordinaryAccounts;
    this.wordsPerOrdinaryAccount = wordsPerOrdinaryAccount;
    this.heavyPremiumWords = heavyPremiumWords;
  }

  int totalAccounts() {
    return ordinaryAccounts + (heavyPremiumWords > 0 ? 1 : 0);
  }

  int totalWords() {
    return ordinaryAccounts * wordsPerOrdinaryAccount + heavyPremiumWords;
  }
}
