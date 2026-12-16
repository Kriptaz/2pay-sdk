package az.twopay.sdk;

import az.twopay.sdk.model.Rates;

/** Current prices and fees. */
public final class RatesApi {
  private final Transport transport;

  RatesApi(Transport transport) {
    this.transport = transport;
  }

  /** Rates and fees, the networks open for buying and selling, and whether new orders are paused. */
  public Rates get() {
    return get(null);
  }

  public Rates get(RequestOptions options) {
    return transport.call(Operation.GET_RATES, null, null, null, Rates.class, options);
  }
}
