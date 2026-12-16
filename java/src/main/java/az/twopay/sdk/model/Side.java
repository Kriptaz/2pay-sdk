package az.twopay.sdk.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;
import com.fasterxml.jackson.annotation.JsonProperty;

/** {@code buy}: you pay AZN and receive USDT. {@code sell}: you send USDT and receive AZN. */
public enum Side {
  @JsonProperty("buy") BUY,
  @JsonProperty("sell") SELL,
  /** A value this version of the SDK does not know. */
  @JsonEnumDefaultValue UNKNOWN
}
