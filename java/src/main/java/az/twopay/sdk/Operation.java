package az.twopay.sdk;

/**
 * Every operation of the API by its OpenAPI {@code operationId}. {@link #retrySafe()} operations
 * may be sent again after a failure that leaves their outcome unknown: reads, and
 * {@code createOrder}, which is idempotent on {@code clientOrderId}.
 */
public enum Operation {
  GET_RATES("getRates", "GET", "/v1/rates", true),
  CREATE_QUOTE("createQuote", "POST", "/v1/quotes", false),
  CREATE_ORDER("createOrder", "POST", "/v1/orders", true),
  LIST_ORDERS("listOrders", "GET", "/v1/orders", true),
  GET_ORDER("getOrder", "GET", "/v1/orders/{id}", true),
  SUBMIT_PAYMENT("submitPayment", "POST", "/v1/orders/{id}/payment", false),
  CANCEL_ORDER("cancelOrder", "POST", "/v1/orders/{id}/cancel", false),
  GET_ACCOUNT("getAccount", "GET", "/v1/account", true),
  TEST_WEBHOOK("testWebhook", "POST", "/v1/webhooks/test", false),
  SIMULATE_ORDER("simulateOrder", "POST", "/v1/sandbox/orders/{id}/simulate", false),
  GET_OPEN_API("getOpenApi", "GET", "/v1/openapi.yaml", true);

  private final String operationId;
  private final String method;
  private final String path;
  private final boolean retrySafe;

  Operation(String operationId, String method, String path, boolean retrySafe) {
    this.operationId = operationId;
    this.method = method;
    this.path = path;
    this.retrySafe = retrySafe;
  }

  /** The OpenAPI {@code operationId}, e.g. {@code createOrder}. */
  public String operationId() {
    return operationId;
  }

  /** {@code GET} or {@code POST}. */
  public String method() {
    return method;
  }

  /** The path template, e.g. {@code /v1/orders/{id}}. */
  public String path() {
    return path;
  }

  /** Whether sending it twice is harmless. */
  public boolean retrySafe() {
    return retrySafe;
  }
}
