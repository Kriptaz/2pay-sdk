package az.twopay.sdk;

import az.twopay.sdk.model.WebhookEvent;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Verifies webhook deliveries from 2Pay. Use the raw body exactly as received, before any JSON
 * parsing: the signature covers those bytes.
 *
 * <pre>{@code
 * WebhookEvent event = Webhooks.verify(rawBody, request::getHeader, webhookSecret);
 * }</pre>
 */
public final class Webhooks {
  /** 5 minutes, as the API's own signature window. */
  public static final Duration DEFAULT_TOLERANCE = Duration.ofMinutes(5);

  private Webhooks() {}

  /** Checks a delivery and returns its event; headers are looked up by name, in any letter case your server gives. */
  public static WebhookEvent verify(byte[] payload, Function<String, String> header, String secret) {
    return verify(payload, header, secret, DEFAULT_TOLERANCE, System.currentTimeMillis());
  }

  /** As {@link #verify(byte[], Function, String)}, with the body as a UTF-8 string. */
  public static WebhookEvent verify(String payload, Function<String, String> header, String secret) {
    return verify(Objects.requireNonNull(payload, "payload").getBytes(StandardCharsets.UTF_8), header, secret);
  }

  /** As {@link #verify(byte[], Function, String)}, with the headers as a map (single values or lists, any key case). */
  public static WebhookEvent verify(byte[] payload, Map<String, ?> headers, String secret) {
    return verify(payload, fromMap(headers), secret);
  }

  /** As {@link #verify(byte[], Function, String, Duration, long)}, with the headers as a map. */
  public static WebhookEvent verify(byte[] payload, Map<String, ?> headers, String secret, Duration tolerance, long nowMillis) {
    return verify(payload, fromMap(headers), secret, tolerance, nowMillis);
  }

  /**
   * Checks a delivery: both signing headers present, {@code X-2Pay-Signature} the HMAC of
   * {@code "<X-2Pay-Timestamp>.<raw body>"} (compared in constant time), the timestamp within
   * {@code tolerance} of {@code nowMillis}, and a body that is an event. Deduplicate on the
   * event's id: deliveries can repeat and arrive out of order.
   *
   * @throws TwoPayWebhookException when any check fails
   */
  public static WebhookEvent verify(byte[] payload, Function<String, String> header, String secret, Duration tolerance, long nowMillis) {
    Objects.requireNonNull(payload, "payload");
    Objects.requireNonNull(header, "header");
    Objects.requireNonNull(tolerance, "tolerance");
    if (secret == null || secret.isEmpty()) throw new IllegalArgumentException("secret is required");
    String timestamp = trim(header.apply("X-2Pay-Timestamp"));
    String signature = trim(header.apply("X-2Pay-Signature"));
    if (timestamp == null || signature == null) {
      throw new TwoPayWebhookException(TwoPayWebhookException.Reason.MISSING_HEADER, "The X-2Pay-Timestamp and X-2Pay-Signature headers are required");
    }
    if (!timestamp.matches("\\d{1,16}")) {
      throw new TwoPayWebhookException(TwoPayWebhookException.Reason.TIMESTAMP_OUT_OF_RANGE, "X-2Pay-Timestamp is not unix time in milliseconds");
    }
    if (!Signing.signaturesEqual(signature, Signing.signWebhook(secret, timestamp, payload))) {
      throw new TwoPayWebhookException(TwoPayWebhookException.Reason.INVALID_SIGNATURE, "The webhook signature does not match the body");
    }
    if (Math.abs(nowMillis - Long.parseLong(timestamp)) > tolerance.toMillis()) {
      throw new TwoPayWebhookException(TwoPayWebhookException.Reason.TIMESTAMP_OUT_OF_RANGE, "The webhook timestamp is too far from now");
    }
    try {
      JsonNode node = Json.MAPPER.readTree(payload);
      if (node == null || !node.isObject() || !node.path("id").isTextual() || !node.path("type").isTextual() || !node.path("data").isObject()) {
        throw new TwoPayWebhookException(TwoPayWebhookException.Reason.INVALID_BODY, "The webhook body is not a 2Pay event");
      }
      return Json.MAPPER.treeToValue(node, WebhookEvent.class);
    } catch (IOException e) {
      throw new TwoPayWebhookException(TwoPayWebhookException.Reason.INVALID_BODY, "The webhook body is not valid JSON");
    }
  }

  private static Function<String, String> fromMap(Map<String, ?> headers) {
    Objects.requireNonNull(headers, "headers");
    return name -> {
      for (Map.Entry<String, ?> e : headers.entrySet()) {
        if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
          Object v = e.getValue();
          if (v instanceof Collection) {
            Collection<?> c = (Collection<?>) v;
            return c.isEmpty() ? null : String.valueOf(c.iterator().next());
          }
          return v == null ? null : String.valueOf(v);
        }
      }
      return null;
    };
  }

  private static String trim(String value) {
    if (value == null) return null;
    String t = value.trim();
    return t.isEmpty() ? null : t;
  }
}
