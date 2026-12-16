package az.twopay.sdk.model;

/** Filters and paging of {@code orders().list}. Immutable: each {@code with…} returns a copy. */
public final class ListOrdersParams {
  private final OrderStatus status;
  private final Integer limit;
  private final String cursor;

  private ListOrdersParams(OrderStatus status, Integer limit, String cursor) {
    this.status = status;
    this.limit = limit;
    this.cursor = cursor;
  }

  /** Every order, 50 a page. */
  public static ListOrdersParams all() {
    return new ListOrdersParams(null, null, null);
  }

  /** Only orders with this status. */
  public ListOrdersParams withStatus(OrderStatus status) {
    return new ListOrdersParams(status, limit, cursor);
  }

  /** Page size, 1–100 (default 50). */
  public ListOrdersParams withLimit(int limit) {
    return new ListOrdersParams(status, limit, cursor);
  }

  /** {@code nextCursor} of the previous page. */
  public ListOrdersParams withCursor(String cursor) {
    return new ListOrdersParams(status, limit, cursor);
  }

  public OrderStatus getStatus() {
    return status;
  }

  public Integer getLimit() {
    return limit;
  }

  public String getCursor() {
    return cursor;
  }
}
