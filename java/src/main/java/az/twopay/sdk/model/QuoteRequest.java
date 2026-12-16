package az.twopay.sdk.model;

import java.math.BigDecimal;
import java.util.Objects;

/** What {@code quotes().create} prices: a buy in AZN or a sell in USDT, on one network. */
public final class QuoteRequest {
  private final Side side;
  private final String amount;
  private final Network network;

  /** {@code amount} as the API takes it: AZN with up to 2 decimals for a buy, USDT with up to 6 for a sell. */
  public QuoteRequest(Side side, String amount, Network network) {
    this.side = Objects.requireNonNull(side, "side");
    this.amount = Objects.requireNonNull(amount, "amount");
    this.network = Objects.requireNonNull(network, "network");
  }

  /** Buy USDT for {@code azn} AZN (up to 2 decimals). */
  public static QuoteRequest buy(BigDecimal azn, Network network) {
    return new QuoteRequest(Side.BUY, Objects.requireNonNull(azn, "azn").toPlainString(), network);
  }

  /** Sell {@code usdt} USDT (up to 6 decimals) for AZN. */
  public static QuoteRequest sell(BigDecimal usdt, Network network) {
    return new QuoteRequest(Side.SELL, Objects.requireNonNull(usdt, "usdt").toPlainString(), network);
  }

  public Side getSide() {
    return side;
  }

  public String getAmount() {
    return amount;
  }

  public Network getNetwork() {
    return network;
  }
}
