package az.twopay.sdk.model;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Map;

/** One side's price and fees. */
public final class SideRates {
  private BigDecimal rate;
  private BigDecimal platformRate;
  private Map<String, BigDecimal> networkFees;
  private BigDecimal minAmount;
  private BigDecimal minUsdt;

  private SideRates() {}

  /** AZN per 1 unit of the stablecoin. */
  public BigDecimal getRate() {
    return rate;
  }

  /** Platform fee as a fraction: 0.015 is 1.5%. */
  public BigDecimal getPlatformRate() {
    return platformRate;
  }

  /** Network fee in the stablecoin per network id, for every network of the stablecoin (also those not offered now). */
  public Map<String, BigDecimal> getNetworkFees() {
    return networkFees == null ? Collections.emptyMap() : Collections.unmodifiableMap(networkFees);
  }

  /** The network fee in the stablecoin on one network, or {@code null}. */
  public BigDecimal getNetworkFee(Network network) {
    return networkFees == null ? null : networkFees.get(network.name());
  }

  /** Smallest order in the stablecoin: for a buy what is received after fees, for a sell what is sent. */
  public BigDecimal getMinAmount() {
    return minAmount != null ? minAmount : minUsdt;
  }

  /** The older name of {@link #getMinAmount()}, the same value. */
  public BigDecimal getMinUsdt() {
    return minUsdt;
  }
}
