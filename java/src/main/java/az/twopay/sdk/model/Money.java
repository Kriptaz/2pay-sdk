package az.twopay.sdk.model;

import java.math.BigDecimal;

/** An amount: AZN with 2 decimals, a stablecoin (USDT, USDC) with 6. */
public final class Money {
  private BigDecimal amount;
  private Currency currency;

  private Money() {}

  public BigDecimal getAmount() {
    return amount;
  }

  public Currency getCurrency() {
    return currency;
  }

  @Override
  public String toString() {
    return (amount == null ? "?" : amount.toPlainString()) + " " + currency;
  }
}
