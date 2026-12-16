package az.twopay.sdk;

/** The two 2Pay APIs. Each refuses the other's keys. */
public enum Environment {
  /** Real money: {@code https://api.2pay.az}, keys {@code tp_live_…}. */
  LIVE("live", "https://api.2pay.az", "tp_live_"),
  /** Test keys, simulated orders, no real money: {@code https://api-sandbox.2pay.az}, keys {@code tp_test_…}. */
  SANDBOX("sandbox", "https://api-sandbox.2pay.az", "tp_test_");

  private final String id;
  private final String baseUrl;
  private final String keyPrefix;

  Environment(String id, String baseUrl, String keyPrefix) {
    this.id = id;
    this.baseUrl = baseUrl;
    this.keyPrefix = keyPrefix;
  }

  /** {@code live} or {@code sandbox}, as the {@code X-2Pay-Environment} header says it. */
  public String id() {
    return id;
  }

  /** The API's origin, e.g. {@code https://api.2pay.az}. */
  public String baseUrl() {
    return baseUrl;
  }

  /** How this environment's key ids start. */
  public String keyPrefix() {
    return keyPrefix;
  }

  /** The environment a key id belongs to, or {@code null} when its prefix is neither. */
  public static Environment fromKey(String apiKey) {
    for (Environment e : values()) {
      if (apiKey != null && apiKey.startsWith(e.keyPrefix)) return e;
    }
    return null;
  }
}
