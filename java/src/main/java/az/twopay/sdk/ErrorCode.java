package az.twopay.sdk;

/** Stable error codes of the API ({@code ErrorCode} in the OpenAPI document). */
public enum ErrorCode {
  VALIDATION_ERROR,
  UNAUTHENTICATED,
  INVALID_SIGNATURE,
  FORBIDDEN,
  NOT_FOUND,
  QUOTE_NOT_FOUND,
  ORDER_NOT_FOUND,
  QUOTE_EXPIRED,
  QUOTE_ALREADY_USED,
  IDEMPOTENCY_CONFLICT,
  ORDER_EXPIRED,
  ORDER_NOT_AWAITING_PAYMENT,
  ORDER_NOT_REVIEWABLE,
  ORDER_NOT_CANCELLABLE,
  TX_ALREADY_USED,
  AMOUNT_BUSY,
  ORDERS_PAUSED,
  AMOUNT_OUT_OF_RANGE,
  LIMIT_EXCEEDED,
  UNSUPPORTED_ASSET,
  UNSUPPORTED_NETWORK,
  INVALID_ADDRESS,
  RATE_LIMITED,
  INTERNAL_ERROR,
  RATE_UNAVAILABLE,
  SERVICE_UNAVAILABLE,
  /** A code this version of the SDK does not know (see {@link TwoPayApiException#getCode()}). */
  UNKNOWN;

  /** The constant for a code, {@link #UNKNOWN} for one this SDK does not know. */
  public static ErrorCode of(String code) {
    if (code != null) {
      for (ErrorCode c : values()) {
        if (c != UNKNOWN && c.name().equals(code)) return c;
      }
    }
    return UNKNOWN;
  }
}
