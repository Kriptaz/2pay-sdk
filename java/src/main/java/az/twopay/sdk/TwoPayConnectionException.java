package az.twopay.sdk;

/** The request got no answer: the connection failed, the timeout passed or the thread was interrupted. */
public class TwoPayConnectionException extends TwoPayException {
  private static final long serialVersionUID = 1L;

  private final boolean timedOut;

  public TwoPayConnectionException(String message, Throwable cause, boolean timedOut) {
    super(message, cause);
    this.timedOut = timedOut;
  }

  /** {@code true} when the timeout ended the request. */
  public boolean isTimedOut() {
    return timedOut;
  }
}
