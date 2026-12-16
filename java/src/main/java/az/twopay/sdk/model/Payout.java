package az.twopay.sdk.model;

/** What 2Pay paid for a completed sell. */
public final class Payout {
  private Money amount;
  private Money usdt;
  private boolean adjusted;

  private Payout() {}

  /** The AZN paid to your payout account. */
  public Money getAmount() {
    return amount;
  }

  /** The USDT that AZN was paid for. */
  public Money getUsdt() {
    return usdt;
  }

  /** {@code true} when 2Pay paid for the USDT that arrived instead of the order's amount. */
  public boolean isAdjusted() {
    return adjusted;
  }
}
