package az.twopay.sdk.model;

import az.twopay.sdk.ApiResource;
import java.time.Instant;
import java.util.Collections;
import java.util.List;

/** Current rates and fees, the networks open now, and whether new orders are paused. */
public final class Rates extends ApiResource {
  private SideRates buy;
  private SideRates sell;
  private List<Network> buyNetworks;
  private List<Network> sellNetworks;
  private boolean ordersPaused;
  private String fetchedAt;

  private Rates() {}

  public SideRates getBuy() {
    return buy;
  }

  public SideRates getSell() {
    return sell;
  }

  /** Networks you can buy USDT on now. */
  public List<Network> getBuyNetworks() {
    return buyNetworks == null ? Collections.emptyList() : Collections.unmodifiableList(buyNetworks);
  }

  /** Networks you can sell USDT on now. */
  public List<Network> getSellNetworks() {
    return sellNetworks == null ? Collections.emptyList() : Collections.unmodifiableList(sellNetworks);
  }

  /** {@code true} while 2Pay has paused new quotes and orders ({@code 409 ORDERS_PAUSED}). */
  public boolean isOrdersPaused() {
    return ordersPaused;
  }

  public Instant getFetchedAt() {
    return Times.parse(fetchedAt);
  }
}
