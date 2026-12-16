package az.twopay.sdk.model;

import az.twopay.sdk.ApiResource;

/** The result of sending a {@code ping} to your webhook URL. */
public final class WebhookTestResult extends ApiResource {
  private boolean delivered;
  private Integer status;
  private String error;

  private WebhookTestResult() {}

  /** Your endpoint answered 2xx. */
  public boolean isDelivered() {
    return delivered;
  }

  /** Your endpoint's HTTP status, if it answered. */
  public Integer getStatus() {
    return status;
  }

  /** Why it was not delivered. */
  public String getError() {
    return error;
  }
}
