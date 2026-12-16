package az.twopay.sdk;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An in-process stand-in for the 2Pay B2B API that checks every signature the way the gateway and
 * the partners service do (the 2Pay API's gateway and partners service): the three
 * headers, the key's environment, a timestamp within 5 minutes, HMAC-SHA256 over
 * "&lt;timestamp&gt;\n&lt;METHOD&gt;\n&lt;path?query as sent&gt;\n&lt;sha256(body)&gt;", and each
 * signature once. Behind it, a small model of quotes, orders, idempotency, payment notices,
 * cancels, paging and the sandbox simulator, with the API's status codes and error codes. The same
 * model as the TypeScript SDK's test/mockApi.ts.
 */
final class MockApi implements AutoCloseable {
  static final Path OPENAPI_PATH = Paths.get("..", "openapi", "openapi.yaml");
  private static final List<String> NETWORKS = Arrays.asList("TRC20", "BEP20", "SOL", "ARBITRUM", "AVAXC", "TON", "ERC20", "MANTLE");
  private static final long WINDOW_MS = 5 * 60 * 1000;
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final JsonNodeFactory F = JsonNodeFactory.instance;

  static final class Recorded {
    final String method;
    final String url;
    final Map<String, String> headers;
    final String body;

    Recorded(String method, String url, Map<String, String> headers, String body) {
      this.method = method;
      this.url = url;
      this.headers = headers;
      this.body = body;
    }

    String header(String name) {
      return headers.get(name.toLowerCase(Locale.ROOT));
    }
  }

  static final class Fault {
    String match;
    int status;
    String code;
    String rawBody;
    final Map<String, String> headers = new HashMap<>();
    /** "before": close without handling; "after": handle, then close without an answer. */
    String drop;
    long delayMs;
    int times = 1;

    static Fault on(String match) {
      Fault f = new Fault();
      f.match = match;
      return f;
    }

    Fault status(int status, String code) {
      this.status = status;
      this.code = code;
      return this;
    }

    Fault raw(int status, String body) {
      this.status = status;
      this.rawBody = body;
      return this;
    }

    Fault header(String name, String value) {
      headers.put(name, value);
      return this;
    }

    Fault drop(String when) {
      this.drop = when;
      return this;
    }

    Fault delay(long ms) {
      this.delayMs = ms;
      return this;
    }

    Fault times(int n) {
      this.times = n;
      return this;
    }
  }

  private static final class HttpError extends RuntimeException {
    private static final long serialVersionUID = 1L;
    final int status;
    final String code;

    HttpError(int status, String code, String message) {
      super(message);
      this.status = status;
      this.code = code;
    }
  }

  private static final class Answer {
    final int status;
    final JsonNode body;
    final Map<String, String> headers;

    Answer(int status, JsonNode body) {
      this(status, body, Collections.emptyMap());
    }

    Answer(int status, JsonNode body, Map<String, String> headers) {
      this.status = status;
      this.body = body;
      this.headers = headers;
    }
  }

  final List<Recorded> requests = new CopyOnWriteArrayList<>();
  final List<Fault> faults = new CopyOnWriteArrayList<>();
  final AtomicInteger handled = new AtomicInteger();
  final String environment;
  final String apiKey;
  final String apiSecret;
  volatile String webhookUrl;
  volatile String webhookSecret = "whsec_mock";

  private final HttpServer server;
  private final ExecutorService executor = Executors.newCachedThreadPool();
  private final Set<String> nonces = new HashSet<>();
  private final Map<String, ObjectNode> quotes = new HashMap<>();
  private final List<ObjectNode> orders = new ArrayList<>();
  private final Map<String, String[]> byClientId = new HashMap<>();
  private final AtomicInteger seq = new AtomicInteger();

  MockApi() throws IOException {
    this("sandbox");
  }

  MockApi(String environment) throws IOException {
    this.environment = environment;
    this.apiKey = environment.equals("sandbox") ? "tp_test_mock0001" : "tp_live_mock0001";
    this.apiSecret = "tps_mocksecret";
    this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", this::handle);
    server.setExecutor(executor);
    server.start();
  }

  String url() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  synchronized int orderCount() {
    return orders.size();
  }

  Recorded last() {
    return requests.get(requests.size() - 1);
  }

  @Override
  public void close() {
    server.stop(0);
    executor.shutdownNow();
  }

  private void handle(HttpExchange ex) throws IOException {
    byte[] raw = ex.getRequestBody().readAllBytes();
    String url = ex.getRequestURI().toString();
    String method = ex.getRequestMethod();
    Map<String, String> headers = new LinkedHashMap<>();
    ex.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(Locale.ROOT), v.isEmpty() ? "" : v.get(0)));
    requests.add(new Recorded(method, url, headers, new String(raw, StandardCharsets.UTF_8)));

    String pathOnly = ex.getRequestURI().getRawPath();
    Fault fault = null;
    synchronized (faults) {
      for (Fault f : faults) {
        if (f.times > 0 && (f.match == null || (method + " " + pathOnly).startsWith(f.match))) {
          f.times--;
          fault = f;
          break;
        }
      }
    }
    if (fault != null && fault.delayMs > 0) {
      try {
        Thread.sleep(fault.delayMs);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        ex.close();
        return;
      }
    }
    if (fault != null && "before".equals(fault.drop)) {
      ex.close(); // no answer: the connection is closed
      return;
    }

    ex.getResponseHeaders().set("X-Request-Id", "req_" + seq.incrementAndGet());
    ex.getResponseHeaders().set("X-2Pay-Environment", environment);
    if (fault != null && fault.drop == null) {
      fault.headers.forEach((k, v) -> ex.getResponseHeaders().set(k, v));
      if (fault.rawBody != null) {
        ex.getResponseHeaders().set("Content-Type", "text/html");
        write(ex, fault.status == 0 ? 502 : fault.status, fault.rawBody.getBytes(StandardCharsets.UTF_8));
      } else {
        send(ex, fault.status == 0 ? 500 : fault.status, error(fault.code == null ? "INTERNAL_ERROR" : fault.code, "Injected failure"));
      }
      return;
    }

    try {
      if (method.equals("GET") && pathOnly.equals("/v1/openapi.yaml")) {
        ex.getResponseHeaders().set("Content-Type", "application/yaml; charset=utf-8");
        write(ex, 200, Files.readAllBytes(OPENAPI_PATH));
        return;
      }
      ex.getResponseHeaders().set("Cache-Control", "no-store");
      verify(method, url, headers, raw);
      handled.incrementAndGet();
      Answer answer;
      synchronized (this) {
        answer = route(method, ex.getRequestURI(), new String(raw, StandardCharsets.UTF_8));
      }
      if (fault != null && "after".equals(fault.drop)) {
        ex.close();
        return;
      }
      answer.headers.forEach((k, v) -> ex.getResponseHeaders().set(k, v));
      send(ex, answer.status, answer.body);
    } catch (HttpError e) {
      send(ex, e.status, error(e.code, e.getMessage()));
    } catch (RuntimeException e) {
      send(ex, 500, error("INTERNAL_ERROR", String.valueOf(e)));
    }
  }

  private static ObjectNode error(String code, String message) {
    ObjectNode body = F.objectNode();
    body.putObject("error").put("code", code).put("message", message);
    return body;
  }

  private static void send(HttpExchange ex, int status, JsonNode body) throws IOException {
    ex.getResponseHeaders().set("Content-Type", "application/json");
    write(ex, status, JSON.writeValueAsBytes(body));
  }

  private static void write(HttpExchange ex, int status, byte[] body) throws IOException {
    ex.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
    try (OutputStream out = ex.getResponseBody()) {
      out.write(body);
    }
  }

  private void verify(String method, String url, Map<String, String> headers, byte[] body) {
    String key = headers.get("x-api-key");
    String ts = headers.get("x-timestamp");
    String sig = headers.get("x-signature");
    if (key == null || ts == null || sig == null || key.isEmpty() || ts.isEmpty() || sig.isEmpty()) {
      throw new HttpError(401, "UNAUTHENTICATED", "Sign the request with the X-Api-Key, X-Timestamp and X-Signature headers");
    }
    if (!ts.matches("-?\\d+")) throw new HttpError(401, "INVALID_SIGNATURE", "X-Timestamp must be unix time in milliseconds");
    if (environment.equals("live") && key.startsWith("tp_test_")) {
      throw new HttpError(401, "INVALID_SIGNATURE", "This is a sandbox key: send it to https://api-sandbox.2pay.az");
    }
    if (environment.equals("sandbox") && key.startsWith("tp_live_")) {
      throw new HttpError(401, "INVALID_SIGNATURE", "This is a live key: send it to https://api.2pay.az");
    }
    if (!key.equals(apiKey) || sig.length() != 64) throw new HttpError(401, "INVALID_SIGNATURE", "Invalid API key or signature");
    if (Math.abs(System.currentTimeMillis() - Long.parseLong(ts)) > WINDOW_MS) {
      throw new HttpError(401, "INVALID_SIGNATURE", "Request timestamp is outside the allowed 5 minute window");
    }
    // Computed here independently of Signing: HMAC over the canonical string.
    String canonical = ts + "\n" + method.toUpperCase(Locale.ROOT) + "\n" + url + "\n" + TestCrypto.sha256Hex(body);
    String expected = TestCrypto.hmacHex(apiSecret, canonical);
    String given = sig.toLowerCase(Locale.ROOT);
    if (!expected.equals(given)) throw new HttpError(401, "INVALID_SIGNATURE", "Invalid API key or signature");
    synchronized (nonces) {
      if (!nonces.add(given)) {
        throw new HttpError(401, "INVALID_SIGNATURE", "This request was already used; sign every request, including retries, with a fresh timestamp");
      }
    }
  }

  private Answer route(String method, URI uri, String raw) {
    String path = uri.getRawPath();
    Matcher m;
    if (method.equals("GET") && path.equals("/v1/rates")) return new Answer(200, rates());
    if (method.equals("POST") && path.equals("/v1/quotes")) return new Answer(201, quote(json(raw)));
    if (method.equals("POST") && path.equals("/v1/orders")) return createOrder(json(raw));
    if (method.equals("GET") && path.equals("/v1/orders")) return new Answer(200, list(query(uri.getRawQuery())));
    if (method.equals("GET") && path.equals("/v1/account")) return new Answer(200, account());
    if (method.equals("POST") && path.equals("/v1/webhooks/test")) return new Answer(200, ping());
    if ((m = Pattern.compile("^/v1/orders/([^/]+)$").matcher(path)).matches() && method.equals("GET")) return new Answer(200, find(m.group(1)));
    if ((m = Pattern.compile("^/v1/orders/([^/]+)/payment$").matcher(path)).matches() && method.equals("POST")) {
      return new Answer(200, payment(m.group(1), json(raw)));
    }
    if ((m = Pattern.compile("^/v1/orders/([^/]+)/cancel$").matcher(path)).matches() && method.equals("POST")) return new Answer(200, cancel(m.group(1)));
    if ((m = Pattern.compile("^/v1/sandbox/orders/([^/]+)/simulate$").matcher(path)).matches() && method.equals("POST") && environment.equals("sandbox")) {
      return new Answer(200, simulate(m.group(1), json(raw)));
    }
    throw new HttpError(404, "NOT_FOUND", "Not found");
  }

  private static ObjectNode json(String raw) {
    if (raw.isEmpty()) return F.objectNode();
    try {
      JsonNode node = JSON.readTree(raw);
      if (!(node instanceof ObjectNode)) throw new HttpError(400, "VALIDATION_ERROR", "body: malformed JSON");
      return (ObjectNode) node;
    } catch (IOException e) {
      throw new HttpError(400, "VALIDATION_ERROR", "body: malformed JSON");
    }
  }

  private static Map<String, String> query(String raw) {
    Map<String, String> q = new HashMap<>();
    if (raw == null) return q;
    for (String pair : raw.split("&")) {
      int eq = pair.indexOf('=');
      String k = eq < 0 ? pair : pair.substring(0, eq);
      String v = eq < 0 ? "" : java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
      q.put(k, v);
    }
    return q;
  }

  private static String text(JsonNode node, String field) {
    JsonNode v = node.get(field);
    return v != null && v.isTextual() ? v.asText() : null;
  }

  private ObjectNode quote(ObjectNode input) {
    String side = text(input, "side");
    String amount = text(input, "amount");
    String network = text(input, "network");
    String asset = input.has("asset") ? text(input, "asset") : "USDT";
    if (!"buy".equals(side) && !"sell".equals(side)) throw new HttpError(400, "VALIDATION_ERROR", "side: buy or sell");
    if (!"USDT".equals(asset) && !"USDC".equals(asset)) throw new HttpError(422, "UNSUPPORTED_ASSET", "asset: unsupported stablecoin (USDT or USDC)");
    String pattern = side.equals("buy") ? "\\d{1,12}(\\.\\d{1,2})?" : "\\d{1,12}(\\.\\d{1,6})?";
    if (amount == null || !amount.matches(pattern)) throw new HttpError(400, "VALIDATION_ERROR", "amount: malformed");
    if (network == null || !networksOf(asset).contains(network)) throw new HttpError(422, "UNSUPPORTED_NETWORK", "Unsupported network");
    ObjectNode q = F.objectNode();
    q.put("id", UUID.randomUUID().toString()).put("side", side).put("asset", asset).put("network", network).put("amount", amount);
    q.put("expiresAt", System.currentTimeMillis() + WINDOW_MS).put("used", false);
    quotes.put(q.get("id").asText(), q);
    return quoteBody(q);
  }

  private Answer createOrder(ObjectNode input) {
    String quoteId = text(input, "quoteId");
    String clientOrderId = text(input, "clientOrderId");
    JsonNode wallet = input.get("walletAddress");
    if (quoteId == null || !quoteId.matches("[0-9a-f-]{36}")) throw new HttpError(400, "VALIDATION_ERROR", "quoteId: a UUID");
    if (clientOrderId == null || !clientOrderId.matches("[A-Za-z0-9._:-]{1,64}")) {
      throw new HttpError(400, "VALIDATION_ERROR", "clientOrderId: 1-64 of A-Z a-z 0-9 . _ : -");
    }
    String[] previous = byClientId.get(clientOrderId);
    if (previous != null) {
      if (!previous[0].equals(quoteId)) throw new HttpError(409, "IDEMPOTENCY_CONFLICT", "clientOrderId was used with another quote");
      return new Answer(200, find(previous[1]), Collections.singletonMap("Idempotent-Replayed", "true"));
    }
    ObjectNode q = quotes.get(quoteId);
    if (q == null) throw new HttpError(404, "QUOTE_NOT_FOUND", "Quote not found");
    if (q.get("used").asBoolean()) throw new HttpError(409, "QUOTE_ALREADY_USED", "The quote already has an order");
    if (q.get("expiresAt").asLong() < System.currentTimeMillis()) throw new HttpError(409, "QUOTE_EXPIRED", "The quote has expired. Request a new one.");
    boolean buy = q.get("side").asText().equals("buy");
    if (buy && (wallet == null || !wallet.isTextual())) throw new HttpError(400, "VALIDATION_ERROR", "walletAddress: required for a buy");
    if (!buy && wallet != null) throw new HttpError(400, "VALIDATION_ERROR", "walletAddress: not allowed for a sell");
    q.put("used", true);
    String now = Instant.now().toString();
    ObjectNode quote = quoteBody(q);
    ObjectNode order = F.objectNode();
    order.put("id", UUID.randomUUID().toString());
    order.put("reference", String.format("2P-%08d", orders.size() + 1));
    order.put("clientOrderId", clientOrderId);
    order.put("side", q.get("side").asText());
    order.put("status", "pending_payment");
    order.put("asset", q.get("asset").asText());
    order.put("network", q.get("network").asText());
    if (buy) order.put("walletAddress", wallet.asText());
    else order.putNull("walletAddress");
    order.set("send", quote.get("send"));
    order.set("receive", quote.get("receive"));
    order.set("rate", quote.get("rate"));
    order.set("fees", quote.get("fees"));
    ObjectNode instructions = order.putObject("paymentInstructions");
    if (buy) {
      instructions.put("method", "bank_transfer").set("amount", quote.get("send"));
      instructions.put("bankAccount", "AZ00 SBOX 0000 0000 0000 0000 0000").put("reference", "2P-REF");
    } else {
      instructions.put("method", "crypto_deposit").set("amount", quote.get("send"));
      instructions.put("network", q.get("network").asText()).put("address", "TSandboxDepositAddressxxxxxxxxxxxx");
    }
    order.putNull("paymentReference").putNull("depositTxHash").putNull("payoutTxHash").putNull("payout").putNull("rejectionReason");
    order.put("paymentDeadline", Instant.now().plus(Duration.ofHours(2)).toString());
    order.put("createdAt", now).put("updatedAt", now);
    orders.add(0, order);
    byClientId.put(clientOrderId, new String[] {quoteId, order.get("id").asText()});
    return new Answer(201, order);
  }

  private ObjectNode find(String id) {
    for (ObjectNode o : orders) {
      if (o.get("id").asText().equals(id) || o.get("clientOrderId").asText().equals(id)) return o;
    }
    throw new HttpError(404, "ORDER_NOT_FOUND", "Order not found");
  }

  private ObjectNode list(Map<String, String> params) {
    String status = params.get("status");
    int limit;
    try {
      limit = Integer.parseInt(params.getOrDefault("limit", "50"));
    } catch (NumberFormatException e) {
      limit = -1;
    }
    if (limit < 1 || limit > 100) throw new HttpError(400, "VALIDATION_ERROR", "limit: 1-100");
    int offset = 0;
    String cursor = params.get("cursor");
    if (cursor != null && !cursor.isEmpty()) {
      // Base64 with padding, so it must travel percent-encoded and be signed as sent.
      String decoded;
      try {
        decoded = new String(Base64.getDecoder().decode(cursor), StandardCharsets.UTF_8);
      } catch (IllegalArgumentException e) {
        decoded = "";
      }
      Matcher m = Pattern.compile("^offset:(\\d+)$").matcher(decoded);
      if (!m.matches()) throw new HttpError(400, "VALIDATION_ERROR", "cursor: invalid");
      offset = Integer.parseInt(m.group(1));
    }
    List<ObjectNode> all = new ArrayList<>();
    for (ObjectNode o : orders) if (status == null || o.get("status").asText().equals(status)) all.add(o);
    ObjectNode page = F.objectNode();
    page.putArray("data").addAll(all.subList(Math.min(offset, all.size()), Math.min(offset + limit, all.size())));
    if (offset + limit < all.size()) {
      page.put("nextCursor", Base64.getEncoder().encodeToString(("offset:" + (offset + limit)).getBytes(StandardCharsets.UTF_8)));
    } else {
      page.putNull("nextCursor");
    }
    return page;
  }

  private ObjectNode payment(String id, ObjectNode input) {
    ObjectNode order = find(id);
    if (!order.get("status").asText().equals("pending_payment")) {
      throw new HttpError(409, "ORDER_NOT_AWAITING_PAYMENT", "Payment was already reported, or the order is closed");
    }
    if (order.get("side").asText().equals("buy")) {
      String reference = text(input, "reference");
      if (reference == null || reference.trim().length() < 3) throw new HttpError(400, "VALIDATION_ERROR", "reference: required");
      order.put("paymentReference", reference.trim());
    } else {
      String tx = text(input, "txHash");
      if (tx == null || !tx.matches("[0-9a-f]{64}")) throw new HttpError(400, "VALIDATION_ERROR", "txHash: malformed");
      for (ObjectNode o : orders) {
        if (tx.equals(text(o, "depositTxHash"))) throw new HttpError(409, "TX_ALREADY_USED", "The transaction hash was already reported");
      }
      order.put("depositTxHash", tx);
    }
    order.put("status", "payment_submitted").put("updatedAt", Instant.now().toString());
    return order;
  }

  private ObjectNode cancel(String id) {
    ObjectNode order = find(id);
    if (!order.get("status").asText().equals("pending_payment")) {
      throw new HttpError(409, "ORDER_NOT_CANCELLABLE", "Only pending_payment orders can be cancelled");
    }
    order.put("status", "cancelled").put("updatedAt", Instant.now().toString());
    return order;
  }

  private ObjectNode simulate(String id, ObjectNode input) {
    ObjectNode order = find(id);
    String action = text(input, "action");
    if (action == null || !Arrays.asList("complete", "reject", "expire", "pause_deposit", "resume_deposit").contains(action)) {
      throw new HttpError(400, "VALIDATION_ERROR", "action: unknown");
    }
    String status = order.get("status").asText();
    if (action.equals("complete") || action.equals("reject")) {
      if (!status.equals("payment_submitted")) throw new HttpError(409, "ORDER_NOT_REVIEWABLE", "The order is not payment_submitted");
      if (action.equals("reject")) {
        String reason = text(input, "reason");
        order.put("status", "rejected").put("rejectionReason", reason != null ? reason : "Rejected by the 2Pay sandbox simulator");
      } else {
        order.put("status", "completed");
        if (order.get("side").asText().equals("buy")) {
          order.put("payoutTxHash", "f".repeat(64));
        } else {
          BigDecimal sent = new BigDecimal(order.get("send").get("amount").asText());
          String given = text(input, "usdtReceived");
          BigDecimal received = given != null ? new BigDecimal(given) : sent;
          boolean adjusted = received.compareTo(sent) < 0;
          ObjectNode payout = order.putObject("payout");
          if (adjusted) {
            payout.putObject("amount").put("amount", received.multiply(new BigDecimal("1.6")).setScale(2, RoundingMode.HALF_UP).toPlainString()).put("currency", "AZN");
          } else {
            payout.set("amount", order.get("receive"));
          }
          payout.putObject("usdt").put("amount", received.setScale(6, RoundingMode.HALF_UP).toPlainString()).put("currency", order.get("asset").asText());
          payout.put("adjusted", adjusted);
        }
      }
    } else if (action.equals("expire")) {
      if (!status.equals("pending_payment")) throw new HttpError(409, "ORDER_NOT_AWAITING_PAYMENT", "The order is not pending_payment");
      order.put("status", "expired");
    } else {
      if (!order.get("side").asText().equals("sell")) {
        throw new HttpError(400, "VALIDATION_ERROR", "action: pause_deposit and resume_deposit take a sell order");
      }
      ObjectNode instructions = (ObjectNode) order.get("paymentInstructions");
      if (action.equals("pause_deposit")) instructions.put("paused", true);
      else instructions.remove("paused");
    }
    order.put("updatedAt", Instant.now().toString());
    return order;
  }

  private ObjectNode account() {
    ObjectNode a = F.objectNode();
    a.put("id", "6f1d1c3e-1b8e-4a49-9d4c-2f1e0b9a7c55").put("name", "Mock Bank").put("status", "active");
    a.put("payoutAccount", "AZ21NABZ00000000137010001944").put("maxOrderAzn", "100000.00").put("dailyLimitAzn", "500000.00");
    if (webhookUrl == null) a.putNull("webhookUrl");
    else a.put("webhookUrl", webhookUrl);
    a.put("createdAt", "2026-12-01T10:00:00.000Z").put("kind", "bank").put("taxId", "1234567891").put("contactEmail", "api@example.com");
    ObjectNode key = a.putArray("keys").addObject();
    key.put("id", apiKey).put("label", "server").putArray("allowedIps");
    key.put("createdAt", "2026-12-01T10:00:00.000Z").putNull("lastUsedAt").putNull("revokedAt");
    return a;
  }

  private ObjectNode ping() {
    ObjectNode result = F.objectNode();
    String target = webhookUrl;
    if (target == null) {
      return result.put("delivered", false).putNull("status").put("error", "No webhook URL is configured for this account");
    }
    String eventId = "evt_test_" + UUID.randomUUID().toString().substring(0, 8);
    String body = "{\"id\":\"" + eventId + "\",\"type\":\"ping\",\"createdAt\":\"" + Instant.now() + "\",\"data\":{}}";
    String ts = Long.toString(System.currentTimeMillis());
    String signature = TestCrypto.hmacHex(webhookSecret, ts + "." + body);
    try {
      HttpResponse<Void> res = HttpClient.newHttpClient().send(
          HttpRequest.newBuilder(URI.create(target))
              .header("Content-Type", "application/json")
              .header("User-Agent", "2Pay-Webhooks/1")
              .header("X-2Pay-Event-Id", eventId)
              .header("X-2Pay-Timestamp", ts)
              .header("X-2Pay-Signature", signature)
              .POST(HttpRequest.BodyPublishers.ofString(body))
              .build(),
          HttpResponse.BodyHandlers.discarding());
      boolean ok = res.statusCode() >= 200 && res.statusCode() < 300;
      result.put("delivered", ok).put("status", res.statusCode());
      if (ok) result.putNull("error");
      else result.put("error", "endpoint answered " + res.statusCode());
      return result;
    } catch (IOException e) {
      return result.put("delivered", false).putNull("status").put("error", e.toString());
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return result.put("delivered", false).putNull("status").put("error", "interrupted");
    }
  }

  /** The stablecoins the mock offers and the networks of each (USDC: not on TRC20, TON or MANTLE). */
  static final List<String> USDC_NETWORKS = Arrays.asList("BEP20", "SOL", "ARBITRUM", "AVAXC", "ERC20");

  private static List<String> networksOf(String asset) {
    return asset.equals("USDC") ? USDC_NETWORKS : NETWORKS;
  }

  private static ObjectNode assetRates(String asset) {
    ObjectNode r = F.objectNode();
    r.put("asset", asset);
    for (String side : new String[] {"buy", "sell"}) {
      ObjectNode s = r.putObject(side);
      s.put("rate", side.equals("buy") ? "1.7050" : "1.6950").put("platformRate", "0.015");
      ObjectNode fees = s.putObject("networkFees");
      for (String n : networksOf(asset)) fees.put(n, n.equals("ERC20") ? "5" : "1");
      s.put("minAmount", "15").put("minUsdt", "15");
    }
    networksOf(asset).forEach(r.putArray("buyNetworks")::add);
    networksOf(asset).stream().filter(n -> !n.equals("MANTLE")).forEach(r.putArray("sellNetworks")::add);
    return r;
  }

  private static ObjectNode rates() {
    ObjectNode r = assetRates("USDT");
    ArrayNode assets = r.putArray("assets");
    assets.add(assetRates("USDT"));
    assets.add(assetRates("USDC"));
    r.put("ordersPaused", false).put("fetchedAt", Instant.now().toString());
    return r;
  }

  private static ObjectNode quoteBody(ObjectNode q) {
    boolean buy = q.get("side").asText().equals("buy");
    BigDecimal rate = new BigDecimal(buy ? "1.705" : "1.695");
    BigDecimal amount = new BigDecimal(q.get("amount").asText());
    BigDecimal fee = new BigDecimal("0.985");
    ObjectNode body = F.objectNode();
    String asset = q.get("asset").asText();
    body.put("id", q.get("id").asText()).put("side", q.get("side").asText()).put("asset", asset).put("network", q.get("network").asText());
    ObjectNode send = body.putObject("send");
    ObjectNode receive = body.putObject("receive");
    if (buy) {
      send.put("amount", amount.setScale(2, RoundingMode.HALF_UP).toPlainString()).put("currency", "AZN");
      receive.put("amount", amount.divide(rate, 10, RoundingMode.HALF_UP).multiply(fee).subtract(BigDecimal.ONE).setScale(6, RoundingMode.HALF_UP).toPlainString())
          .put("currency", asset);
    } else {
      send.put("amount", amount.setScale(6, RoundingMode.HALF_UP).toPlainString()).put("currency", asset);
      receive.put("amount", amount.subtract(BigDecimal.ONE).multiply(rate).multiply(fee).setScale(2, RoundingMode.HALF_UP).toPlainString()).put("currency", "AZN");
    }
    body.put("rate", rate.setScale(4, RoundingMode.HALF_UP).toPlainString());
    ObjectNode fees = body.putObject("fees");
    fees.putObject("network").put("amount", "1.000000").put("currency", asset);
    fees.put("platformRate", "0.015");
    body.put("expiresAt", Instant.ofEpochMilli(q.get("expiresAt").asLong()).toString());
    return body;
  }
}
