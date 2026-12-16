package az.twopay.sdk.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;

/**
 * The stablecoins 2Pay trades: USDT (Tether), open to every company, and USDC (Circle, not on
 * TRC20, TON or MANTLE), once 2Pay opens it to yours. {@link Rates#getAssets()} lists the ones
 * you can trade now.
 */
public enum Asset {
  USDT,
  USDC,
  /** A stablecoin this version of the SDK does not know. */
  @JsonEnumDefaultValue UNKNOWN
}
