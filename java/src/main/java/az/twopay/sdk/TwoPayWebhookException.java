package az.twopay.sdk;

/** A webhook delivery failed verification: do not trust it, answer 400. */
public class TwoPayWebhookException extends TwoPayException {
  private static final long serialVersionUID = 1L;

  /** Why a delivery was refused. */
  public enum Reason {
    MISSING_HEADER,
    INVALID_SIGNATURE,
    TIMESTAMP_OUT_OF_RANGE,
    INVALID_BODY
  }

  private final Reason reason;

  public TwoPayWebhookException(Reason reason, String message) {
    super(message);
    this.reason = reason;
  }

  public Reason getReason() {
    return reason;
  }
}
