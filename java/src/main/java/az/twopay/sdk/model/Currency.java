package az.twopay.sdk.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;

/** The currencies of the API: AZN and the stablecoins. */
public enum Currency {
  AZN,
  USDT,
  USDC,
  /** A value this version of the SDK does not know. */
  @JsonEnumDefaultValue UNKNOWN
}
