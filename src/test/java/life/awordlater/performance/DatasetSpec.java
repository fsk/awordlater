package life.awordlater.performance;

enum DatasetSpec {
  SMALL("small", 10, 100, 0),
  MEDIUM("medium", 100, 100, 0),
  LARGE("large", 100, 1_000, 0),
  VERY_LARGE("very-large", 1_000, 1_000, 0),
  TEN_THOUSAND("ten-thousand", 10, 100, 10_000),
  HEAVY_PREMIUM("heavy-premium", 10, 100, 100_000);

  final String id;
  final int ordinaryAccounts;
  final int wordsPerOrdinaryAccount;
  final int extraPremiumWords;

  DatasetSpec(String id, int ordinaryAccounts, int wordsPerOrdinaryAccount, int extraPremiumWords) {
    this.id = id;
    this.ordinaryAccounts = ordinaryAccounts;
    this.wordsPerOrdinaryAccount = wordsPerOrdinaryAccount;
    this.extraPremiumWords = extraPremiumWords;
  }

  int totalAccounts() {
    return ordinaryAccounts + (extraPremiumWords > 0 ? 1 : 0);
  }

  int totalWords() {
    return ordinaryAccounts * wordsPerOrdinaryAccount + extraPremiumWords;
  }

  boolean hasExtraPremiumDictionary() {
    return extraPremiumWords > 0;
  }
}
