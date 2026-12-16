package az.twopay.sdk;

/** The API answered with an error ({@code {"error": {"code", "message"}}}). */
public class TwoPayApiException extends TwoPayException {
  private static final long serialVersionUID = 1L;

  private final int status;
  private final String code;
  private final String requestId;
  private final String environment;

  public TwoPayApiException(int status, String code, String message, String requestId, String environment) {
    super(message);
    this.status = status;
    this.code = code;
    this.requestId = requestId;
    this.environment = environment;
  }

  /** HTTP status, e.g. 409. */
  public int getStatus() {
    return status;
  }

  /** The code as the API sent it, e.g. {@code QUOTE_EXPIRED}; {@code HTTP_<status>} when the answer had no error body. */
  public String getCode() {
    return code;
  }

  /** The code as a constant; {@link ErrorCode#UNKNOWN} for a code this SDK does not know. */
  public ErrorCode getErrorCode() {
    return ErrorCode.of(code);
  }

  /** {@code X-Request-Id} of the answer: quote it when you contact 2Pay. */
  public String getRequestId() {
    return requestId;
  }

  /** {@code X-2Pay-Environment} of the answer: {@code live} or {@code sandbox}. */
  public String getEnvironment() {
    return environment;
  }

  @Override
  public String toString() {
    return "TwoPayApiException{status=" + status + ", code=" + code + ", message=" + getMessage() + ", requestId=" + requestId + "}";
  }
}
