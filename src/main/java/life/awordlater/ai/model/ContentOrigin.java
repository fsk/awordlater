package life.awordlater.ai.model;

public enum ContentOrigin {
  MOCK,
  AI_GENERATED;

  public boolean mock() {
    return this == MOCK;
  }

  public static ContentOrigin fromProvider(String providerName) {
    if (providerName != null && "MOCK".equalsIgnoreCase(providerName)) {
      return MOCK;
    }
    return AI_GENERATED;
  }
}
