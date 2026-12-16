package az.twopay.sdk.model;

import java.math.BigDecimal;

/** The fees locked with a quote or order. */
public final class Fees {
  private Money network;
  private BigDecimal platformRate;

  private Fees() {}

  /** Network fee in the order's stablecoin (taken from what you receive on a buy, from what you send on a sell). */
  public Money getNetwork() {
    return network;
  }

  /** Platform fee as a fraction: 0.015 is 1.5%. */
  public BigDecimal getPlatformRate() {
    return platformRate;
  }
}
