package life.awordlater.performance;

final class BenchmarkIterations {

  private BenchmarkIterations() {}

  static boolean fastMode() {
    return "fast".equalsIgnoreCase(System.getProperty("performance.mode", "full"));
  }

  static int warmup(Scenario scenario) {
    return override("warmup", scenario, fastMode() ? scenario.fastWarmup : scenario.warmup);
  }

  static int samples(Scenario scenario) {
    return override("samples", scenario, fastMode() ? scenario.fastSamples : scenario.samples);
  }

  static int listingSamples(int dictionarySize) {
    if (dictionarySize >= 100_000 && !fastMode()) {
      return Integer.getInteger("performance.samples.listing.large", 30);
    }
    return samples(Scenario.LISTING);
  }

  static int listingWarmup(int dictionarySize) {
    if (dictionarySize >= 100_000 && !fastMode()) {
      return Integer.getInteger("performance.warmup.listing.large", 5);
    }
    return warmup(Scenario.LISTING);
  }

  private static int override(String kind, Scenario scenario, int fallback) {
    return Integer.getInteger("performance." + kind + "." + scenario.property, fallback);
  }

  enum Scenario {
    SESSION("session", 50, 500, 5, 20),
    ID_PROJECTION("ids", 10, 100, 3, 10),
    LISTING("listing", 5, 30, 2, 5),
    PLAN_CREATE("planCreate", 5, 30, 2, 5),
    PLAN_REPLAY("planReplay", 10, 100, 3, 10),
    USAGE("usage", 20, 200, 5, 20),
    WORD_WRITE("wordWrite", 5, 30, 2, 5),
    SCHEDULING("scheduling", 10, 100, 3, 10);

    final String property;
    final int warmup;
    final int samples;
    final int fastWarmup;
    final int fastSamples;

    Scenario(String property, int warmup, int samples, int fastWarmup, int fastSamples) {
      this.property = property;
      this.warmup = warmup;
      this.samples = samples;
      this.fastWarmup = fastWarmup;
      this.fastSamples = fastSamples;
    }
  }
}
