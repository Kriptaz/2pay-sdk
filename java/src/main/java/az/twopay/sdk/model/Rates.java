package az.twopay.sdk.model;

import az.twopay.sdk.ApiResource;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Current rates and fees, the networks open now, and whether new orders are paused. The top-level
 * prices and networks are USDT's; {@link #getAssets()} lists every stablecoin you can trade now.
 */
public final class Rates extends ApiResource {
  private Asset asset;
  private SideRates buy;
  private SideRates sell;
  private List<Network> buyNetworks;
  private List<Network> sellNetworks;
  private List<AssetRates> assets;
  private boolean ordersPaused;
  private String fetchedAt;

  private Rates() {}

  /** {@link Asset#USDT}: the top-level prices are USDT's. */
  public Asset getAsset() {
    return asset;
  }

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

  /** Every stablecoin you can trade now, USDT first, each with its own prices and networks. */
  public List<AssetRates> getAssets() {
    return assets == null ? Collections.emptyList() : Collections.unmodifiableList(assets);
  }

  /** One stablecoin's prices and networks, if you can trade it now. */
  public Optional<AssetRates> findAsset(Asset code) {
    return getAssets().stream().filter(a -> a.getAsset() == code).findFirst();
  }

  /** {@code true} while 2Pay has paused new quotes and orders ({@code 409 ORDERS_PAUSED}). */
  public boolean isOrdersPaused() {
    return ordersPaused;
  }

  public Instant getFetchedAt() {
    return Times.parse(fetchedAt);
  }
}
