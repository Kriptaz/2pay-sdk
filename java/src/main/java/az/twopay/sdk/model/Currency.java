package az.twopay.sdk.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;

/** The two currencies of the API. */
public enum Currency {
  AZN,
  USDT,
  /** A value this version of the SDK does not know. */
  @JsonEnumDefaultValue UNKNOWN
}
