package az.twopay.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import az.twopay.sdk.model.OrderStatus;
import az.twopay.sdk.model.WebhookEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Shared by every SDK; the 2Pay API's own tests check the same file against
 * the server's own signing.
 */
class SigningTest {
  private static final JsonNode VECTORS = read();

  private static JsonNode read() {
    try {
      return new ObjectMapper().readTree(Paths.get("..", "testdata", "signing-vectors.json").toFile());
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  static Stream<JsonNode> requestVectors() {
    return StreamSupport.stream(VECTORS.get("requests").spliterator(), false);
  }

  static Stream<JsonNode> webhookVectors() {
    return StreamSupport.stream(VECTORS.get("webhooks").spliterator(), false);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("requestVectors")
  void signsRequestsAsTheServerDoes(JsonNode v) {
    byte[] body = v.get("body").asText().getBytes(StandardCharsets.UTF_8);
    long ts = v.get("timestamp").asLong();
    String method = v.get("method").asText();
    String path = v.get("pathWithQuery").asText();
    String secret = v.get("secret").asText();
    assertEquals(v.get("bodySha256").asText(), Signing.sha256Hex(body));
    assertEquals(v.get("canonical").asText(), Signing.canonicalRequest(ts, method, path, body));
    assertEquals(v.get("signature").asText(), Signing.signRequest(secret, ts, method, path, body));
    Map<String, String> expected = new LinkedHashMap<>();
    expected.put("X-Api-Key", "tp_test_k");
    expected.put("X-Timestamp", Long.toString(ts));
    expected.put("X-Signature", v.get("signature").asText());
    assertEquals(expected, Signing.signedHeaders("tp_test_k", secret, ts, method, path, body));
    if (body.length == 0) assertEquals(Signing.sha256Hex(null), v.get("bodySha256").asText());
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("webhookVectors")
  void verifiesWebhooksAsTheServerSignsThem(JsonNode v) {
    String ts = v.get("timestamp").asText();
    byte[] body = v.get("body").asText().getBytes(StandardCharsets.UTF_8);
    String secret = v.get("secret").asText();
    assertEquals(v.get("signature").asText(), Signing.signWebhook(secret, ts, body));
    Map<String, String> headers = new HashMap<>();
    headers.put("x-2pay-timestamp", ts);
    headers.put("x-2pay-signature", v.get("signature").asText());
    WebhookEvent event = Webhooks.verify(body, headers, secret, Webhooks.DEFAULT_TOLERANCE, v.get("timestamp").asLong() + 1000);
    JsonNode parsed = readTree(v.get("body").asText());
    assertEquals(parsed.get("id").asText(), event.getId());
    assertEquals(parsed.get("type").asText(), event.getType());
  }

  @Test
  void readsAnOrderUpdatedEvent() {
    JsonNode v = VECTORS.get("webhooks").get(0);
    String ts = v.get("timestamp").asText();
    Function<String, String> header = name -> name.equalsIgnoreCase("X-2Pay-Timestamp") ? ts : name.equalsIgnoreCase("X-2Pay-Signature") ? v.get("signature").asText().toUpperCase() : null;
    WebhookEvent event = Webhooks.verify(v.get("body").asText().getBytes(StandardCharsets.UTF_8), header, v.get("secret").asText(), Webhooks.DEFAULT_TOLERANCE, v.get("timestamp").asLong());
    assertEquals("evt_1042", event.getId());
    assertTrue(event.isOrderUpdated());
    assertFalse(event.isPing());
    assertEquals(OrderStatus.COMPLETED, event.getData().getStatus());
    assertEquals(OrderStatus.COMPLETED, event.getData().getOrder().getStatus());
    assertTrue(event.getCreatedAt().toEpochMilli() > 0);
    // Headers as a map of lists, in any letter case.
    Map<String, Object> lists = new HashMap<>();
    lists.put("X-2PAY-TIMESTAMP", Collections.singletonList(ts));
    lists.put("X-2Pay-Signature", Arrays.asList(v.get("signature").asText()));
    assertEquals("evt_1042", Webhooks.verify(v.get("body").asText().getBytes(StandardCharsets.UTF_8), lists, v.get("secret").asText(), Webhooks.DEFAULT_TOLERANCE, v.get("timestamp").asLong()).getId());
  }

  @Test
  void refusesAMissingHeaderAnotherBodyAnotherSecretAndAnOldOrFutureTimestamp() {
    JsonNode v = VECTORS.get("webhooks").get(0);
    long ts = v.get("timestamp").asLong();
    String body = v.get("body").asText();
    String secret = v.get("secret").asText();
    String sig = v.get("signature").asText();

    assertEquals(TwoPayWebhookException.Reason.MISSING_HEADER, failure(body, String.valueOf(ts), null, secret, ts, Webhooks.DEFAULT_TOLERANCE));
    // A body parsed and serialized again is not the body that was signed.
    String reformatted = readTree(body).toPrettyString();
    assertEquals(TwoPayWebhookException.Reason.INVALID_SIGNATURE, failure(reformatted, String.valueOf(ts), sig, secret, ts, Webhooks.DEFAULT_TOLERANCE));
    assertEquals(TwoPayWebhookException.Reason.INVALID_SIGNATURE, failure(body, String.valueOf(ts), sig, "whsec_other", ts, Webhooks.DEFAULT_TOLERANCE));
    assertEquals(TwoPayWebhookException.Reason.INVALID_SIGNATURE, failure(body, String.valueOf(ts), sig.substring(2), secret, ts, Webhooks.DEFAULT_TOLERANCE));
    assertEquals(TwoPayWebhookException.Reason.TIMESTAMP_OUT_OF_RANGE, failure(body, String.valueOf(ts), sig, secret, ts + 5 * 60 * 1000 + 1, Webhooks.DEFAULT_TOLERANCE));
    assertEquals(TwoPayWebhookException.Reason.TIMESTAMP_OUT_OF_RANGE, failure(body, String.valueOf(ts), sig, secret, ts - 5 * 60 * 1000 - 1, Webhooks.DEFAULT_TOLERANCE));
    assertEquals(TwoPayWebhookException.Reason.TIMESTAMP_OUT_OF_RANGE, failure(body, "soon", sig, secret, ts, Webhooks.DEFAULT_TOLERANCE));
    assertEquals("evt_1042", verify(body, String.valueOf(ts), sig, secret, ts + 9 * 60 * 1000, Duration.ofMinutes(10)).getId());
    assertThrows(IllegalArgumentException.class, () -> verify(body, String.valueOf(ts), sig, "", ts, Webhooks.DEFAULT_TOLERANCE));
  }

  @Test
  void refusesACorrectlySignedBodyThatIsNotAnEvent() {
    long ts = System.currentTimeMillis();
    for (String body : new String[] {"not json", "[]", "{\"id\":\"evt_1\"}"}) {
      String sig = Signing.signWebhook("whsec_x", String.valueOf(ts), body.getBytes(StandardCharsets.UTF_8));
      assertEquals(TwoPayWebhookException.Reason.INVALID_BODY, failure(body, String.valueOf(ts), sig, "whsec_x", ts, Webhooks.DEFAULT_TOLERANCE), body);
    }
  }

  @Test
  void comparesSignaturesIgnoringCase() {
    assertTrue(Signing.signaturesEqual("abcdef", "ABCDEF"));
    assertFalse(Signing.signaturesEqual("abcdef", "abcde0"));
    assertFalse(Signing.signaturesEqual("abcdef", null));
  }

  private static WebhookEvent verify(String body, String ts, String sig, String secret, long now, Duration tolerance) {
    Map<String, String> headers = new HashMap<>();
    if (ts != null) headers.put("X-2Pay-Timestamp", ts);
    if (sig != null) headers.put("X-2Pay-Signature", sig);
    return Webhooks.verify(body.getBytes(StandardCharsets.UTF_8), headers, secret, tolerance, now);
  }

  private static TwoPayWebhookException.Reason failure(String body, String ts, String sig, String secret, long now, Duration tolerance) {
    return assertThrows(TwoPayWebhookException.class, () -> verify(body, ts, sig, secret, now, tolerance)).getReason();
  }

  private static JsonNode readTree(String json) {
    try {
      return new ObjectMapper().readTree(json);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }
}
