package az.twopay.sdk.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Set on an {@code order.updated} event only when a sell order's deposit address was paused or resumed. */
public enum WebhookChange {
  @JsonProperty("deposit_paused") DEPOSIT_PAUSED,
  @JsonProperty("deposit_resumed") DEPOSIT_RESUMED,
  /** A value this version of the SDK does not know. */
  @JsonEnumDefaultValue UNKNOWN
}
