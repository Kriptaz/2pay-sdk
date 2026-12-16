package az.twopay.sdk.model;

import az.twopay.sdk.ApiResource;
import java.math.BigDecimal;
import java.time.Instant;

/** A price locked for 5 minutes, good for one order. */
public final class Quote extends ApiResource {
  private String id;
  private Side side;
  private Asset asset;
  private Network network;
  private Money send;
  private Money receive;
  private BigDecimal rate;
  private Fees fees;
  private String expiresAt;

  private Quote() {}

  public String getId() {
    return id;
  }

  public Side getSide() {
    return side;
  }

  /** The stablecoin bought or sold. */
  public Asset getAsset() {
    return asset;
  }

  public Network getNetwork() {
    return network;
  }

  /** What you pay: AZN for a buy, the stablecoin for a sell. */
  public Money getSend() {
    return send;
  }

  /** What you get, after fees. */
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

  /** 5 minutes after the quote was made. */
  public Instant getExpiresAt() {
    return Times.parse(expiresAt);
  }
}
