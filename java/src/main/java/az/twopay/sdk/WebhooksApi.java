package az.twopay.sdk;

import az.twopay.sdk.model.WebhookTestResult;

/** Your webhook. To verify deliveries, see {@link Webhooks}. */
public final class WebhooksApi {
  private final Transport transport;

  WebhooksApi(Transport transport) {
    this.transport = transport;
  }

  /** Sends a signed {@code ping} event to your webhook URL now and reports the result. */
  public WebhookTestResult test() {
    return test(null);
  }

  public WebhookTestResult test(RequestOptions options) {
    return transport.call(Operation.TEST_WEBHOOK, null, null, null, WebhookTestResult.class, options);
  }
}
