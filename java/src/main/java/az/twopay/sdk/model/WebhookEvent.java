package az.twopay.sdk.model;

import java.time.Instant;

/** A webhook delivery: {@code order.updated}, or {@code ping} from the webhook test. */
public final class WebhookEvent {
  /** The event type of an order's creation, status change or deposit pause. */
  public static final String ORDER_UPDATED = "order.updated";
  /** The event type of {@code POST /v1/webhooks/test}. */
  public static final String PING = "ping";

  private String id;
  private String type;
  private String createdAt;
  private Data data;

  private WebhookEvent() {}

  /** {@code evt_<n>} ({@code evt_test_<hex>} for a ping); deduplicate on it. */
  public String getId() {
    return id;
  }

  /** {@link #ORDER_UPDATED} or {@link #PING}. */
  public String getType() {
    return type;
  }

  public boolean isOrderUpdated() {
    return ORDER_UPDATED.equals(type);
  }

  public boolean isPing() {
    return PING.equals(type);
  }

  /** When the change happened. */
  public Instant getCreatedAt() {
    return Times.parse(createdAt);
  }

  /** The event's data; its fields are {@code null} on a ping. */
  public Data getData() {
    return data;
  }

  /** {@code status} and {@code order}, and {@code change} on a pause event. */
  public static final class Data {
    private OrderStatus status;
    private Order order;
    private WebhookChange change;

    private Data() {}

    /** The status this event reports. */
    public OrderStatus getStatus() {
      return status;
    }

    /** The order when the event was queued (it can already show a later status). */
    public Order getOrder() {
      return order;
    }

    /** Set only on a sell order's pause events; {@code status} is then the order's current status. */
    public WebhookChange getChange() {
      return change;
    }
  }
}
