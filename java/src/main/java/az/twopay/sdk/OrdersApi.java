package az.twopay.sdk;

import az.twopay.sdk.model.ListOrdersParams;
import az.twopay.sdk.model.Order;
import az.twopay.sdk.model.OrderPage;
import az.twopay.sdk.model.OrderRequest;
import az.twopay.sdk.model.PaymentRequest;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Objects;

/** Your orders. Every {@code id} is 2Pay's order id or your {@code clientOrderId}. */
public final class OrdersApi {
  private final Transport transport;

  OrdersApi(Transport transport) {
    this.transport = transport;
  }

  /**
   * Places an order from a quote. Idempotent on {@code clientOrderId}: the same call again returns
   * the order placed before ({@code getLastResponse().isIdempotentReplayed()}), so it is safe to
   * retry, and the SDK does.
   */
  public Order create(OrderRequest request) {
    return create(request, null);
  }

  public Order create(OrderRequest request, RequestOptions options) {
    return transport.call(Operation.CREATE_ORDER, null, null, Objects.requireNonNull(request, "request"), Order.class, options);
  }

  /** One of your orders, by 2Pay id or by your {@code clientOrderId}. */
  public Order get(String id) {
    return get(id, null);
  }

  public Order get(String id, RequestOptions options) {
    return transport.call(Operation.GET_ORDER, id, null, null, Order.class, options);
  }

  /** One page of your orders, newest first. */
  public OrderPage list(ListOrdersParams params) {
    return list(params, null);
  }

  public OrderPage list(ListOrdersParams params, RequestOptions options) {
    return transport.call(Operation.LIST_ORDERS, null, query(params), null, OrderPage.class, options);
  }

  /** Every order matching {@code params} (its cursor ignored), newest first, fetching pages as you iterate. */
  public Iterable<Order> listAll(ListOrdersParams params) {
    return listAll(params, null);
  }

  public Iterable<Order> listAll(ListOrdersParams params, RequestOptions options) {
    ListOrdersParams first = (params == null ? ListOrdersParams.all() : params).withCursor(null);
    return () -> new Iterator<Order>() {
      private List<Order> page = new ArrayList<>();
      private int index;
      private String cursor;
      private boolean started;

      @Override
      public boolean hasNext() {
        while (index >= page.size()) {
          if (started && cursor == null) return false;
          OrderPage next = list(started ? first.withCursor(cursor) : first, options);
          started = true;
          page = next.getData();
          index = 0;
          cursor = next.getNextCursor();
          if (page.isEmpty() && cursor == null) return false;
        }
        return true;
      }

      @Override
      public Order next() {
        if (!hasNext()) throw new NoSuchElementException();
        return page.get(index++);
      }
    };
  }

  /** Reports your payment: {@link PaymentRequest#reference(String)} (buy) or {@link PaymentRequest#txHash(String)} (sell). */
  public Order submitPayment(String id, PaymentRequest request) {
    return submitPayment(id, request, null);
  }

  public Order submitPayment(String id, PaymentRequest request, RequestOptions options) {
    return transport.call(Operation.SUBMIT_PAYMENT, id, null, Objects.requireNonNull(request, "request"), Order.class, options);
  }

  /** Cancels an order that is still {@code pending_payment}. */
  public Order cancel(String id) {
    return cancel(id, null);
  }

  public Order cancel(String id, RequestOptions options) {
    return transport.call(Operation.CANCEL_ORDER, id, null, null, Order.class, options);
  }

  private static String query(ListOrdersParams params) {
    if (params == null) return null;
    StringBuilder q = new StringBuilder();
    if (params.getStatus() != null) q.append("&status=").append(Transport.encode(params.getStatus().value()));
    if (params.getLimit() != null) q.append("&limit=").append(params.getLimit());
    if (params.getCursor() != null && !params.getCursor().isEmpty()) q.append("&cursor=").append(Transport.encode(params.getCursor()));
    return q.length() == 0 ? null : "?" + q.substring(1);
  }
}
