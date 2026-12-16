package az.twopay.sdk.model;

import java.util.Objects;

/**
 * What {@code orders().create} places: a quote and your own {@code clientOrderId}, the
 * idempotency key (1–64 of {@code A-Z a-z 0-9 . _ : -}), and for a buy the receiving wallet.
 */
public final class OrderRequest {
  private final String quoteId;
  private final String clientOrderId;
  private final String walletAddress;

  public OrderRequest(String quoteId, String clientOrderId, String walletAddress) {
    this.quoteId = Objects.requireNonNull(quoteId, "quoteId");
    this.clientOrderId = Objects.requireNonNull(clientOrderId, "clientOrderId");
    this.walletAddress = walletAddress;
  }

  /** A buy: 2Pay sends the quote's stablecoin to {@code walletAddress} on the quote's network. */
  public static OrderRequest buy(String quoteId, String clientOrderId, String walletAddress) {
    return new OrderRequest(quoteId, clientOrderId, Objects.requireNonNull(walletAddress, "walletAddress"));
  }

  /** A sell: no wallet; AZN goes to your company's payout account. */
  public static OrderRequest sell(String quoteId, String clientOrderId) {
    return new OrderRequest(quoteId, clientOrderId, null);
  }

  public String getQuoteId() {
    return quoteId;
  }

  public String getClientOrderId() {
    return clientOrderId;
  }

  public String getWalletAddress() {
    return walletAddress;
  }
}
