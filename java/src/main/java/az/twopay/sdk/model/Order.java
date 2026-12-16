package az.twopay.sdk.model;

import az.twopay.sdk.ApiResource;
import java.math.BigDecimal;
import java.time.Instant;

/** An order of yours. */
public final class Order extends ApiResource {
  private String id;
  private String reference;
  private String clientOrderId;
  private Side side;
  private OrderStatus status;
  private Asset asset;
  private Network network;
  private String walletAddress;
  private Money send;
  private Money receive;
  private BigDecimal rate;
  private Fees fees;
  private PaymentInstructions paymentInstructions;
  private String paymentReference;
  private String depositTxHash;
  private String payoutTxHash;
  private Payout payout;
  private String rejectionReason;
  private String paymentDeadline;
  private String createdAt;
  private String updatedAt;

  private Order() {}

  /** 2Pay's id (UUID). */
  public String getId() {
    return id;
  }

  /** 2Pay's reference, e.g. {@code 2P-7K4M9QXR}. */
  public String getReference() {
    return reference;
  }

  /** Your own id for the order. */
  public String getClientOrderId() {
    return clientOrderId;
  }

  public Side getSide() {
    return side;
  }

  public OrderStatus getStatus() {
    return status;
  }

  /** The stablecoin bought or sold. */
  public Asset getAsset() {
    return asset;
  }

  public Network getNetwork() {
    return network;
  }

  /** Buy: where 2Pay sends the stablecoin; {@code null} for a sell. */
  public String getWalletAddress() {
    return walletAddress;
  }

  /** What you pay as ordered; it never changes. */
  public Money getSend() {
    return send;
  }

  /** What you get as ordered, after fees; it never changes. See {@link #getPayout()} for a completed sell. */
  public Money getReceive() {
    return receive;
  }

  /** AZN per 1 unit of the stablecoin. */
  public BigDecimal getRate() {
    return rate;
  }

  public Fees getFees() {
    return fees;
  }

  public PaymentInstructions getPaymentInstructions() {
    return paymentInstructions;
  }

  /** Buy: the bank transfer reference you reported. */
  public String getPaymentReference() {
    return paymentReference;
  }

  /** Sell: the transaction hash you reported. */
  public String getDepositTxHash() {
    return depositTxHash;
  }

  /** Buy: the stablecoin transfer to you, once recorded. */
  public String getPayoutTxHash() {
    return payoutTxHash;
  }

  /** Sell, once completed: what 2Pay paid; {@code null} otherwise. */
  public Payout getPayout() {
    return payout;
  }

  public String getRejectionReason() {
    return rejectionReason;
  }

  /** 2 hours after the order was created. */
  public Instant getPaymentDeadline() {
    return Times.parse(paymentDeadline);
  }

  public Instant getCreatedAt() {
    return Times.parse(createdAt);
  }

  public Instant getUpdatedAt() {
    return Times.parse(updatedAt);
  }

  @Override
  public String toString() {
    return "Order{" + reference + ", clientOrderId=" + clientOrderId + ", " + side + " " + network + ", " + status + "}";
  }
}
