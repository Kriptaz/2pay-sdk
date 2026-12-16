package az.twopay.sdk.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * {@code pending_payment} → {@code payment_submitted} → {@code completed} | {@code rejected};
 * {@code pending_payment} → {@code expired} | {@code cancelled}.
 */
public enum OrderStatus {
  @JsonProperty("pending_payment") PENDING_PAYMENT("pending_payment"),
  @JsonProperty("payment_submitted") PAYMENT_SUBMITTED("payment_submitted"),
  @JsonProperty("completed") COMPLETED("completed"),
  @JsonProperty("rejected") REJECTED("rejected"),
  @JsonProperty("expired") EXPIRED("expired"),
  @JsonProperty("cancelled") CANCELLED("cancelled"),
  /** A status this version of the SDK does not know. */
  @JsonEnumDefaultValue UNKNOWN("unknown");

  private final String value;

  OrderStatus(String value) {
    this.value = value;
  }

  /** The API's value, e.g. {@code pending_payment}. */
  public String value() {
    return value;
  }

  /** Whether the order never leaves this status. */
  public boolean isFinal() {
    return this == COMPLETED || this == REJECTED || this == EXPIRED || this == CANCELLED;
  }
}
