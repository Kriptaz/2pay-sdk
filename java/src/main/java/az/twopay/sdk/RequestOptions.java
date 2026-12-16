package az.twopay.sdk;

import java.time.Duration;

/** Per-call settings that override the client's. */
public final class RequestOptions {
  private final Duration timeout;
  private final Integer maxRetries;

  private RequestOptions(Duration timeout, Integer maxRetries) {
    this.timeout = timeout;
    this.maxRetries = maxRetries;
  }

  /** No overrides. */
  public static RequestOptions defaults() {
    return new RequestOptions(null, null);
  }

  /** The time each attempt may take. */
  public RequestOptions withTimeout(Duration timeout) {
    if (timeout == null || timeout.isZero() || timeout.isNegative()) throw new IllegalArgumentException("timeout must be positive");
    return new RequestOptions(timeout, maxRetries);
  }

  /** Extra attempts after a failure that is safe to retry (0 to 10). */
  public RequestOptions withMaxRetries(int maxRetries) {
    if (maxRetries < 0 || maxRetries > 10) throw new IllegalArgumentException("maxRetries must be from 0 to 10");
    return new RequestOptions(timeout, maxRetries);
  }

  Duration timeout() {
    return timeout;
  }

  Integer maxRetries() {
    return maxRetries;
  }
}
