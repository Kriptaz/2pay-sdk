package az.twopay.sdk.model;

import java.util.Collections;
import java.util.List;

/** One stablecoin's prices and the networks open for it now (an entry of {@link Rates#getAssets()}). */
public final class AssetRates {
  private Asset asset;
  private SideRates buy;
  private SideRates sell;
  private List<Network> buyNetworks;
  private List<Network> sellNetworks;

  private AssetRates() {}

  public Asset getAsset() {
    return asset;
  }

  public SideRates getBuy() {
    return buy;
  }

  public SideRates getSell() {
    return sell;
  }

  /** Networks you can buy this stablecoin on now. */
  public List<Network> getBuyNetworks() {
    return buyNetworks == null ? Collections.emptyList() : Collections.unmodifiableList(buyNetworks);
  }

  /** Networks you can sell this stablecoin on now. */
  public List<Network> getSellNetworks() {
    return sellNetworks == null ? Collections.emptyList() : Collections.unmodifiableList(sellNetworks);
  }
}
