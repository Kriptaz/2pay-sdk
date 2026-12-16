package az.twopay.sdk;

/**
 * Every error this SDK throws, other than {@link IllegalArgumentException} and
 * {@link NullPointerException} for a wrong argument or option.
 */
public class TwoPayException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  public TwoPayException(String message) {
    super(message);
  }

  public TwoPayException(String message, Throwable cause) {
    super(message, cause);
  }
}
