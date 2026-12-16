package az.twopay.sdk.model;

import az.twopay.sdk.ApiResource;
import java.math.BigDecimal;
import java.time.Instant;

/** A price locked for 5 minutes, good for one order. */
public final class Quote extends ApiResource {
  private String id;
  private Side side;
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

  public Network getNetwork() {
    return network;
  }

  /** What you pay: AZN for a buy, USDT for a sell. */
  public Money getSend() {
    return send;
  }

  /** What you get, after fees. */
  public Money getReceive() {
    return receive;
  }

  /** AZN per 1 USDT. */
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
