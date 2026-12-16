package az.twopay.sdk.model;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * What {@code quotes().create} prices: a buy in AZN or a sell in the stablecoin, on one network.
 * Without an asset it is USDT, as the API takes it.
 */
public final class QuoteRequest {
  private final Side side;
  private final Asset asset;
  private final String amount;
  private final Network network;

  /** {@code amount} as the API takes it: AZN with up to 2 decimals for a buy, USDT with up to 6 for a sell. */
  public QuoteRequest(Side side, String amount, Network network) {
    this(side, null, amount, network);
  }

  /**
   * {@code amount} as the API takes it: AZN with up to 2 decimals for a buy, the stablecoin with up
   * to 6 for a sell; {@code asset} {@code null} is USDT.
   */
  public QuoteRequest(Side side, Asset asset, String amount, Network network) {
    this.side = Objects.requireNonNull(side, "side");
    if (asset == Asset.UNKNOWN) throw new IllegalArgumentException("asset: UNKNOWN is not a stablecoin to ask for");
    this.asset = asset;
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

  /** Buy the stablecoin {@code asset} for {@code azn} AZN (up to 2 decimals). */
  public static QuoteRequest buy(Asset asset, BigDecimal azn, Network network) {
    return new QuoteRequest(Side.BUY, Objects.requireNonNull(asset, "asset"), Objects.requireNonNull(azn, "azn").toPlainString(), network);
  }

  /** Sell {@code amount} of the stablecoin {@code asset} (up to 6 decimals) for AZN. */
  public static QuoteRequest sell(Asset asset, BigDecimal amount, Network network) {
    return new QuoteRequest(Side.SELL, Objects.requireNonNull(asset, "asset"), Objects.requireNonNull(amount, "amount").toPlainString(), network);
  }

  public Side getSide() {
    return side;
  }

  /** The stablecoin; {@code null} (left out of the request) is USDT. */
  public Asset getAsset() {
    return asset;
  }

  public String getAmount() {
    return amount;
  }

  public Network getNetwork() {
    return network;
  }
}
