package az.twopay.sdk.model;

import az.twopay.sdk.ApiResource;
import java.util.Collections;
import java.util.List;

/** One page of your orders, newest first. */
public final class OrderPage extends ApiResource {
  private List<Order> data;
  private String nextCursor;

  private OrderPage() {}

  public List<Order> getData() {
    return data == null ? Collections.emptyList() : Collections.unmodifiableList(data);
  }

  /** Pass it as {@code cursor} for the next page; {@code null} on the last page. */
  public String getNextCursor() {
    return nextCursor;
  }
}
