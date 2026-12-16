package az.twopay.sdk;

/** What the API's answer said besides its body. */
public final class ResponseInfo {
  private final int status;
  private final String requestId;
  private final String environment;
  private final boolean idempotentReplayed;

  ResponseInfo(int status, String requestId, String environment, boolean idempotentReplayed) {
    this.status = status;
    this.requestId = requestId;
    this.environment = environment;
    this.idempotentReplayed = idempotentReplayed;
  }

  /** HTTP status, e.g. 201. */
  public int getStatus() {
    return status;
  }

  /** {@code X-Request-Id}: quote it when you contact 2Pay. */
  public String getRequestId() {
    return requestId;
  }

  /** {@code X-2Pay-Environment}: {@code live} or {@code sandbox}. */
  public String getEnvironment() {
    return environment;
  }

  /** {@code true} when {@code createOrder} returned an order placed before with the same {@code clientOrderId}. */
  public boolean isIdempotentReplayed() {
    return idempotentReplayed;
  }

  @Override
  public String toString() {
    return "ResponseInfo{status=" + status + ", requestId=" + requestId + ", environment=" + environment
        + ", idempotentReplayed=" + idempotentReplayed + "}";
  }
}
