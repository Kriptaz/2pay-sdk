package az.twopay.sdk.model;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Map;

/** One side's price and fees. */
public final class SideRates {
  private BigDecimal rate;
  private BigDecimal platformRate;
  private Map<String, BigDecimal> networkFees;
  private BigDecimal minUsdt;

  private SideRates() {}

  /** AZN per 1 USDT. */
  public BigDecimal getRate() {
    return rate;
  }

  /** Platform fee as a fraction: 0.015 is 1.5%. */
  public BigDecimal getPlatformRate() {
    return platformRate;
  }

  /** Network fee in USDT per network id, for every network (also those not offered now). */
  public Map<String, BigDecimal> getNetworkFees() {
    return networkFees == null ? Collections.emptyMap() : Collections.unmodifiableMap(networkFees);
  }

  /** The network fee in USDT on one network, or {@code null}. */
  public BigDecimal getNetworkFee(Network network) {
    return networkFees == null ? null : networkFees.get(network.name());
  }

  /** Smallest order in USDT: for a buy the USDT received after fees, for a sell the USDT sent. */
  public BigDecimal getMinUsdt() {
    return minUsdt;
  }
}
