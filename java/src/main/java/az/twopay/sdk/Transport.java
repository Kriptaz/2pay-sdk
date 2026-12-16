package az.twopay.sdk;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/** Signs, sends and retries the API's requests, and maps its answers. */
final class Transport {
  private static final Pattern ORDER_ID = Pattern.compile("[A-Za-z0-9._:-]{1,64}");
  private static final long MAX_RETRY_AFTER_MS = 30_000;

  private final String apiKey;
  private final String apiSecret;
  private final String baseUrl;
  private final String userAgent;
  private final HttpClient http;
  private final Duration timeout;
  private final int maxRetries;
  /** The last X-Timestamp this client signed with (see {@link #timestamp()}). */
  private final AtomicLong lastTimestamp = new AtomicLong();

  Transport(String apiKey, String apiSecret, String baseUrl, String userAgent, HttpClient http, Duration timeout, int maxRetries) {
    this.apiKey = apiKey;
    this.apiSecret = apiSecret;
    this.baseUrl = baseUrl;
    this.userAgent = userAgent;
    this.http = http;
    this.timeout = timeout;
    this.maxRetries = maxRetries;
  }

  <T extends ApiResource> T call(Operation op, String id, String query, Object body, Class<T> type, RequestOptions options) {
    String path = op.path();
    if (path.contains("{id}")) path = path.replace("{id}", orderId(id));
    byte[] raw = null;
    if (body != null) {
      try {
        raw = Json.MAPPER.writeValueAsBytes(body);
      } catch (JsonProcessingException e) {
        throw new IllegalArgumentException("The request body could not be written as JSON", e);
      }
    }
    Answer answer = send(op, path + (query == null ? "" : query), raw, options, true);
    T result;
    try {
      result = Json.MAPPER.readValue(answer.body, type);
    } catch (IOException e) {
      throw new TwoPayException("2Pay answered " + op.operationId() + " with a body that is not the expected JSON (request " + answer.info.getRequestId() + ")", e);
    }
    if (result == null) throw new TwoPayException("2Pay answered " + op.operationId() + " with an empty body (request " + answer.info.getRequestId() + ")");
    result.setLastResponse(answer.info);
    return result;
  }

  String text(Operation op, RequestOptions options) {
    return new String(send(op, op.path(), null, options, false).body, StandardCharsets.UTF_8);
  }

  private Answer send(Operation op, String pathWithQuery, byte[] body, RequestOptions options, boolean signed) {
    RequestOptions o = options == null ? RequestOptions.defaults() : options;
    Duration attemptTimeout = o.timeout() != null ? o.timeout() : timeout;
    int retries = o.maxRetries() != null ? o.maxRetries() : maxRetries;
    for (int attempt = 0; ; attempt++) {
      HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + pathWithQuery))
          .timeout(attemptTimeout)
          .header("Accept", "application/json")
          .header("User-Agent", userAgent)
          .method(op.method(), body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body));
      if (body != null) request.header("Content-Type", "application/json");
      if (signed) {
        // A fresh timestamp, so a fresh signature, on every attempt: the API accepts each once.
        Map<String, String> headers = Signing.signedHeaders(apiKey, apiSecret, timestamp(), op.method(), pathWithQuery, body);
        headers.forEach(request::header);
      }

      HttpResponse<byte[]> response;
      try {
        response = http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new TwoPayConnectionException("Interrupted while waiting for 2Pay", e, false);
      } catch (IOException e) {
        boolean timedOut = e instanceof HttpTimeoutException;
        if (op.retrySafe() && attempt < retries) {
          sleep(backoff(attempt));
          continue;
        }
        throw new TwoPayConnectionException(timedOut ? "No answer from 2Pay within " + attemptTimeout.toMillis() + " ms" : "Could not reach 2Pay: " + e.getMessage(), e, timedOut);
      }

      ResponseInfo info = new ResponseInfo(
          response.statusCode(),
          response.headers().firstValue("X-Request-Id").orElse(null),
          response.headers().firstValue("X-2Pay-Environment").orElse(null),
          "true".equals(response.headers().firstValue("Idempotent-Replayed").orElse(null)));
      if (response.statusCode() >= 200 && response.statusCode() < 300) return new Answer(response.body(), info);

      TwoPayApiException error = apiError(response.statusCode(), response.body(), info);
      if (attempt < retries && retryable(error, op.retrySafe())) {
        Long after = retryAfter(response.headers().firstValue("Retry-After").orElse(null));
        long wait = after != null ? after : backoff(attempt);
        if (wait <= MAX_RETRY_AFTER_MS) {
          sleep(wait);
          continue;
        }
      }
      throw error;
    }
  }

  /**
   * Unix milliseconds, never the same twice for this client: two identical requests in the same
   * millisecond would otherwise carry the same signature, and the API accepts each signature once.
   */
  private long timestamp() {
    long now = System.currentTimeMillis();
    return lastTimestamp.updateAndGet(last -> Math.max(now, last + 1));
  }

  static String orderId(String id) {
    if (id == null || !ORDER_ID.matcher(id).matches() || id.equals(".") || id.equals("..")) {
      throw new IllegalArgumentException("An order id is a 2Pay order id or your clientOrderId (1-64 of A-Z a-z 0-9 . _ : -), got " + (id == null ? "null" : "\"" + id + "\""));
    }
    return id;
  }

  /** Percent-encodes a query value as JavaScript's encodeURIComponent does. */
  static String encode(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A").replace("%7E", "~");
  }

  private static TwoPayApiException apiError(int status, byte[] body, ResponseInfo info) {
    String text = new String(body, StandardCharsets.UTF_8).trim();
    String code = "HTTP_" + status;
    String message = text.isEmpty() ? "2Pay answered HTTP " + status : text.substring(0, Math.min(200, text.length()));
    try {
      JsonNode error = Json.MAPPER.readTree(body).path("error");
      if (error.path("code").isTextual()) code = error.path("code").asText();
      if (error.path("message").isTextual()) message = error.path("message").asText();
    } catch (IOException | RuntimeException e) {
      // Not the API's JSON (a proxy's page, for example): keep the status.
    }
    return new TwoPayApiException(status, code, message, info.getRequestId(), info.getEnvironment());
  }

  /**
   * 429 and 503 RATE_UNAVAILABLE are refused before anything happens, so every call may repeat
   * them; other server errors only calls that are safe to send twice.
   */
  private static boolean retryable(TwoPayApiException error, boolean retrySafe) {
    if (error.getStatus() == 429 || "RATE_UNAVAILABLE".equals(error.getCode())) return true;
    int s = error.getStatus();
    return retrySafe && (s == 500 || s == 502 || s == 503 || s == 504);
  }

  private static Long retryAfter(String header) {
    if (header == null) return null;
    try {
      long seconds = Long.parseLong(header.trim());
      return seconds < 0 ? null : seconds * 1000;
    } catch (NumberFormatException e) {
      try {
        long at = ZonedDateTime.parse(header.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
        return Math.max(0, at - System.currentTimeMillis());
      } catch (DateTimeParseException ignored) {
        return null;
      }
    }
  }

  private static long backoff(int attempt) {
    long base = Math.min(500L << Math.min(attempt, 10), 8_000L);
    return base / 2 + ThreadLocalRandom.current().nextLong(base / 2 + 1);
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new TwoPayConnectionException("Interrupted while waiting to retry", e, false);
    }
  }

  private static final class Answer {
    final byte[] body;
    final ResponseInfo info;

    Answer(byte[] body, ResponseInfo info) {
      this.body = body;
      this.info = info;
    }
  }
}
