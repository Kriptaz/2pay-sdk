package az.twopay.sdk;

import az.twopay.sdk.model.Quote;
import az.twopay.sdk.model.QuoteRequest;
import java.util.Objects;

/** Quotes: a price locked for 5 minutes. */
public final class QuotesApi {
  private final Transport transport;

  QuotesApi(Transport transport) {
    this.transport = transport;
  }

  /** Locks a price for 5 minutes; a quote is good for one order. */
  public Quote create(QuoteRequest request) {
    return create(request, null);
  }

  public Quote create(QuoteRequest request, RequestOptions options) {
    return transport.call(Operation.CREATE_QUOTE, null, null, Objects.requireNonNull(request, "request"), Quote.class, options);
  }
}
