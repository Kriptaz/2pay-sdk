package az.twopay.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import az.twopay.sdk.model.Account;
import az.twopay.sdk.model.Asset;
import az.twopay.sdk.model.AssetRates;
import az.twopay.sdk.model.Currency;
import az.twopay.sdk.model.ListOrdersParams;
import az.twopay.sdk.model.Network;
import az.twopay.sdk.model.Order;
import az.twopay.sdk.model.OrderPage;
import az.twopay.sdk.model.OrderRequest;
import az.twopay.sdk.model.OrderStatus;
import az.twopay.sdk.model.PaymentRequest;
import az.twopay.sdk.model.Quote;
import az.twopay.sdk.model.QuoteRequest;
import az.twopay.sdk.model.Rates;
import az.twopay.sdk.model.Side;
import az.twopay.sdk.model.SimulateRequest;
import az.twopay.sdk.model.WebhookEvent;
import az.twopay.sdk.model.WebhookTestResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class ClientTest {
  private static final String TRON_WALLET = "TQeQCrrsKMjjGHopKt2rGajrLTMzNJFRYw";

  private MockApi api;
  private TwoPayClient client;

  @BeforeEach
  void start() throws IOException {
    api = new MockApi();
    client = TwoPayClient.builder().apiKey(api.apiKey).apiSecret(api.apiSecret).baseUrl(api.url()).maxRetries(2).build();
  }

  @AfterEach
  void stop() {
    api.close();
  }

  private static String txHash(int n) {
    return String.format("%064x", n);
  }

  private Order placeBuy(String clientOrderId) {
    Quote quote = client.quotes().create(QuoteRequest.buy(new BigDecimal("1700.00"), Network.TRC20));
    return client.orders().create(OrderRequest.buy(quote.getId(), clientOrderId, TRON_WALLET));
  }

  private static TwoPayApiException apiError(Runnable call) {
    return assertThrows(TwoPayApiException.class, call::run);
  }

  @Nested
  class Configuration {
    @Test
    void takesTheEnvironmentFromTheKey() {
      TwoPayClient sandbox = TwoPayClient.builder().apiKey("tp_test_x").apiSecret("s").build();
      assertEquals(Environment.SANDBOX, sandbox.getEnvironment());
      assertEquals("https://api-sandbox.2pay.az", sandbox.getBaseUrl());
      TwoPayClient live = TwoPayClient.builder().apiKey("tp_live_x").apiSecret("s").build();
      assertEquals(Environment.LIVE, live.getEnvironment());
      assertEquals("https://api.2pay.az", live.getBaseUrl());
      assertEquals(Environment.SANDBOX, TwoPayClient.builder().apiKey("partner_x").apiSecret("s").environment(Environment.SANDBOX).build().getEnvironment());
    }

    @Test
    void refusesAKeyOfTheOtherEnvironmentAnUnknownKeyAndMissingSecrets() {
      IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> TwoPayClient.builder().apiKey("tp_test_x").apiSecret("s").environment(Environment.LIVE).build());
      assertTrue(e.getMessage().contains("sandbox API, not live"), e.getMessage());
      assertThrows(IllegalArgumentException.class, () -> TwoPayClient.builder().apiKey("tp_live_x").apiSecret("s").environment(Environment.SANDBOX).build());
      assertTrue(assertThrows(IllegalArgumentException.class, () -> TwoPayClient.builder().apiKey("abc").apiSecret("s").build()).getMessage().contains("tp_live_ or tp_test_"));
      assertTrue(assertThrows(IllegalArgumentException.class, () -> TwoPayClient.builder().apiKey("tp_test_x").apiSecret("").build()).getMessage().contains("apiSecret"));
      assertTrue(assertThrows(IllegalArgumentException.class, () -> TwoPayClient.builder().apiKey("").apiSecret("s").build()).getMessage().contains("apiKey"));
    }

    @Test
    void takesTheBaseUrlAsAnOriginWithOrWithoutV1() {
      assertEquals("https://api-sandbox.2pay.az", TwoPayClient.normalizeBaseUrl("https://api-sandbox.2pay.az/v1"));
      assertEquals("https://api-sandbox.2pay.az", TwoPayClient.normalizeBaseUrl("https://api-sandbox.2pay.az/v1/"));
      assertEquals("http://localhost:8080", TwoPayClient.normalizeBaseUrl("http://localhost:8080/"));
      assertTrue(assertThrows(IllegalArgumentException.class, () -> TwoPayClient.normalizeBaseUrl("https://example.com/proxy/v1")).getMessage().contains("origin"));
      assertTrue(assertThrows(IllegalArgumentException.class, () -> TwoPayClient.normalizeBaseUrl("ftp://example.com")).getMessage().contains("http"));
      assertTrue(assertThrows(IllegalArgumentException.class, () -> TwoPayClient.normalizeBaseUrl("not a url")).getMessage().contains("not a URL"));
    }

    @Test
    void checksRetryAndTimeoutOptions() {
      assertThrows(IllegalArgumentException.class, () -> TwoPayClient.builder().maxRetries(-1));
      assertThrows(IllegalArgumentException.class, () -> TwoPayClient.builder().timeout(Duration.ZERO));
      assertThrows(IllegalArgumentException.class, () -> RequestOptions.defaults().withMaxRetries(11));
    }
  }

  @Nested
  class SignedRequests {
    @Test
    void signsEveryCallSoTheApiAcceptsItWithAFreshSignatureEachTime() {
      Rates rates = client.rates().get();
      assertTrue(rates.getBuyNetworks().contains(Network.TRC20));
      assertEquals(new BigDecimal("5"), rates.getBuy().getNetworkFee(Network.ERC20));
      client.account().get();
      client.orders().list(ListOrdersParams.all().withStatus(OrderStatus.COMPLETED).withLimit(5));
      assertEquals(3, api.requests.size());
      assertEquals(3, api.handled.get());
      assertEquals(3, new HashSet<>(Arrays.asList(api.requests.get(0).header("x-signature"), api.requests.get(1).header("x-signature"), api.requests.get(2).header("x-signature"))).size());
      for (MockApi.Recorded r : api.requests) {
        assertEquals(api.apiKey, r.header("x-api-key"));
        assertTrue(Math.abs(Long.parseLong(r.header("x-timestamp")) - System.currentTimeMillis()) < 5_000);
        assertTrue(r.header("user-agent").startsWith("2pay-sdk-java/" + Version.SDK_VERSION + " java/"), r.header("user-agent"));
      }
      assertEquals("/v1/orders?status=completed&limit=5", api.requests.get(2).url);
    }

    @Test
    void neverSignsTwoRequestsAlikeEvenIdenticalOnesInTheSameMillisecond() throws Exception {
      ExecutorService pool = Executors.newFixedThreadPool(8);
      try {
        List<Future<Rates>> calls = new ArrayList<>();
        for (int i = 0; i < 25; i++) calls.add(pool.submit(() -> client.rates().get()));
        for (Future<Rates> call : calls) assertNotNull(call.get());
      } finally {
        pool.shutdown();
      }
      assertEquals(25, api.handled.get());
      assertEquals(25, api.requests.stream().map(r -> r.header("x-timestamp")).distinct().count());
    }

    @Test
    void givesTheAnswersDetailsInLastResponseWhichJsonLeavesOut() throws IOException {
      Rates rates = client.rates().get();
      ResponseInfo info = rates.getLastResponse();
      assertEquals(200, info.getStatus());
      assertEquals("req_1", info.getRequestId());
      assertEquals("sandbox", info.getEnvironment());
      assertFalse(info.isIdempotentReplayed());
      String json = Json.MAPPER.writeValueAsString(rates);
      assertFalse(json.contains("lastResponse"), json);
      assertFalse(new ObjectMapper().readTree(json).has("lastResponse"));
    }

    @Test
    void fetchesTheOpenApiDocumentWithoutSigningIt() {
      String yaml = client.openApi();
      assertTrue(yaml.startsWith("openapi: 3.1.0"));
      assertNull(api.last().header("x-signature"));
    }

    @Test
    void surfacesTheApisRefusalOfAKeyOfTheOtherEnvironment() throws IOException {
      try (MockApi live = new MockApi("live")) {
        TwoPayClient wrong = TwoPayClient.builder().apiKey("tp_test_abc").apiSecret("s").baseUrl(live.url()).build();
        TwoPayApiException e = apiError(() -> wrong.rates().get());
        assertEquals(401, e.getStatus());
        assertEquals("INVALID_SIGNATURE", e.getCode());
        assertEquals(ErrorCode.INVALID_SIGNATURE, e.getErrorCode());
        assertEquals("live", e.getEnvironment());
        assertTrue(e.getMessage().contains("sandbox key"), e.getMessage());
      }
    }

    @Test
    void isRefusedWithAWrongSecret() {
      TwoPayClient wrong = TwoPayClient.builder().apiKey(api.apiKey).apiSecret("tps_wrong").baseUrl(api.url()).build();
      TwoPayApiException e = apiError(() -> wrong.rates().get());
      assertEquals(401, e.getStatus());
      assertEquals("INVALID_SIGNATURE", e.getCode());
      assertEquals("req_1", e.getRequestId());
    }
  }

  @Nested
  class Stablecoins {
    @Test
    void readsEveryStablecoinsRatesAndBuysUsdcWithItsAsset() {
      Rates rates = client.rates().get();
      assertEquals(Asset.USDT, rates.getAsset());
      assertEquals(Arrays.asList(Asset.USDT, Asset.USDC), rates.getAssets().stream().map(AssetRates::getAsset).collect(Collectors.toList()));
      AssetRates usdc = rates.findAsset(Asset.USDC).orElseThrow();
      assertFalse(usdc.getBuyNetworks().contains(Network.TRC20));
      assertEquals(new BigDecimal("15"), usdc.getBuy().getMinAmount());
      assertEquals(new BigDecimal("15"), rates.getBuy().getMinUsdt());

      Quote quote = client.quotes().create(QuoteRequest.buy(Asset.USDC, new BigDecimal("1700"), Network.BEP20));
      assertEquals("{\"side\":\"buy\",\"asset\":\"USDC\",\"amount\":\"1700\",\"network\":\"BEP20\"}", api.last().body);
      assertEquals(Asset.USDC, quote.getAsset());
      assertEquals(Currency.USDC, quote.getReceive().getCurrency());
      Order order = client.orders().create(OrderRequest.buy(quote.getId(), "usdc-1", "0x52908400098527886E0F7030069857D2E4169EE7"));
      assertEquals(Asset.USDC, order.getAsset());
      assertEquals(Currency.USDC, order.getReceive().getCurrency());

      TwoPayApiException e = apiError(() -> client.quotes().create(QuoteRequest.sell(Asset.USDC, new BigDecimal("100"), Network.TRC20)));
      assertEquals("UNSUPPORTED_NETWORK", e.getCode());
      assertThrows(IllegalArgumentException.class, () -> new QuoteRequest(Side.BUY, Asset.UNKNOWN, "100", Network.BEP20));
    }
  }

  @Nested
  class Buying {
    @Test
    void quotesOrdersReportsThePaymentAndCompletesInTheSandbox() {
      Quote quote = client.quotes().create(QuoteRequest.buy(new BigDecimal("1700"), Network.TRC20));
      assertEquals(new BigDecimal("1700.00"), quote.getSend().getAmount());
      assertEquals(Currency.AZN, quote.getSend().getCurrency());
      assertEquals("{\"side\":\"buy\",\"amount\":\"1700\",\"network\":\"TRC20\"}", api.last().body);
      Order order = client.orders().create(OrderRequest.buy(quote.getId(), "inv-2026:12.1", TRON_WALLET));
      assertEquals(201, order.getLastResponse().getStatus());
      assertFalse(order.getLastResponse().isIdempotentReplayed());
      assertEquals(OrderStatus.PENDING_PAYMENT, order.getStatus());
      assertEquals(Side.BUY, order.getSide());
      assertEquals("bank_transfer", order.getPaymentInstructions().getMethod());
      assertNotNull(order.getPaymentDeadline());

      Order paid = client.orders().submitPayment(order.getId(), PaymentRequest.reference("FT2610150042"));
      assertEquals(OrderStatus.PAYMENT_SUBMITTED, paid.getStatus());
      Order done = client.sandbox().simulate("inv-2026:12.1", SimulateRequest.complete());
      assertEquals(OrderStatus.COMPLETED, done.getStatus());
      assertTrue(done.getStatus().isFinal());
      assertEquals("f".repeat(64), done.getPayoutTxHash());
      assertEquals(order.getId(), client.orders().get("inv-2026:12.1").getId());
      // The clientOrderId travels in the path as it is (":" is allowed there), signed as sent.
      assertTrue(api.requests.stream().anyMatch(r -> r.url.equals("/v1/orders/inv-2026:12.1")));
    }

    @Test
    void returnsTheSameOrderForTheSameClientOrderIdAndQuoteAndRefusesItWithAnotherQuote() {
      String wallet = "0x52908400098527886E0F7030069857D2E4169EE7";
      Quote quote = client.quotes().create(QuoteRequest.buy(new BigDecimal("500.00"), Network.BEP20));
      Order first = client.orders().create(OrderRequest.buy(quote.getId(), "inv-7", wallet));
      Order again = client.orders().create(OrderRequest.buy(quote.getId(), "inv-7", wallet));
      assertEquals(first.getId(), again.getId());
      assertEquals(200, again.getLastResponse().getStatus());
      assertTrue(again.getLastResponse().isIdempotentReplayed());

      Quote other = client.quotes().create(QuoteRequest.buy(new BigDecimal("500.00"), Network.BEP20));
      TwoPayApiException e = apiError(() -> client.orders().create(OrderRequest.buy(other.getId(), "inv-7", TRON_WALLET)));
      assertEquals(409, e.getStatus());
      assertEquals(ErrorCode.IDEMPOTENCY_CONFLICT, e.getErrorCode());
      assertEquals(1, api.orderCount());
    }

    @Test
    void cancelsAnUnpaidOrderOnce() {
      Order order = placeBuy("inv-cancel");
      assertEquals(OrderStatus.CANCELLED, client.orders().cancel(order.getId()).getStatus());
      TwoPayApiException e = apiError(() -> client.orders().cancel(order.getId()));
      assertEquals(409, e.getStatus());
      assertEquals("ORDER_NOT_CANCELLABLE", e.getCode());
    }
  }

  @Nested
  class Selling {
    @Test
    void paysAnUnderpaidSaleForTheUsdtThatArrivedAndPausesTheDepositAddress() throws IOException {
      Quote quote = client.quotes().create(QuoteRequest.sell(new BigDecimal("1000"), Network.TRC20));
      Order order = client.orders().create(OrderRequest.sell(quote.getId(), "sell-1"));
      assertEquals("{\"quoteId\":\"" + quote.getId() + "\",\"clientOrderId\":\"sell-1\"}", api.last().body);
      assertEquals("crypto_deposit", order.getPaymentInstructions().getMethod());
      assertEquals(Network.TRC20, order.getPaymentInstructions().getNetwork());
      assertTrue(client.sandbox().simulate(order.getId(), SimulateRequest.pauseDeposit()).getPaymentInstructions().isPaused());
      assertFalse(client.sandbox().simulate(order.getId(), SimulateRequest.resumeDeposit()).getPaymentInstructions().isPaused());
      client.orders().submitPayment(order.getId(), PaymentRequest.txHash(txHash(1)));
      Order done = client.sandbox().simulate(order.getId(), SimulateRequest.complete(new BigDecimal("500")));
      assertTrue(done.getPayout().isAdjusted());
      assertEquals(new BigDecimal("500.000000"), done.getPayout().getUsdt().getAmount());
      assertEquals(Currency.USDT, done.getPayout().getUsdt().getCurrency());
      // The request body went out as JSON with only the fields given.
      assertEquals(new ObjectMapper().readTree("{\"action\":\"complete\",\"usdtReceived\":\"500\"}"), new ObjectMapper().readTree(api.last().body));
    }

    @Test
    void rejectsAndExpiresInTheSandbox() {
      Order a = placeBuy("rej-1");
      client.orders().submitPayment(a.getId(), PaymentRequest.reference("FT-1"));
      Order rejected = client.sandbox().simulate(a.getId(), SimulateRequest.reject("Ödəyicinin adı uyğun gəlmir"));
      assertEquals(OrderStatus.REJECTED, rejected.getStatus());
      assertEquals("Ödəyicinin adı uyğun gəlmir", rejected.getRejectionReason());
      Order b = placeBuy("exp-1");
      assertEquals(OrderStatus.EXPIRED, client.sandbox().simulate(b.getId(), SimulateRequest.expire()).getStatus());
    }

    @Test
    void doesNotSendSimulateWithALiveKey() {
      TwoPayClient live = TwoPayClient.builder().apiKey("tp_live_x").apiSecret("s").baseUrl(api.url()).build();
      IllegalStateException e = assertThrows(IllegalStateException.class, () -> live.sandbox().simulate("x", SimulateRequest.complete()));
      assertTrue(e.getMessage().contains("sandbox"));
      assertEquals(0, api.requests.size());
    }
  }

  @Nested
  class Listing {
    @Test
    void pagesWithTheCursorAsGivenPercentEncodedAndSignedAsSent() {
      for (int i = 0; i < 5; i++) placeBuy("page-" + i);
      OrderPage first = client.orders().list(ListOrdersParams.all().withLimit(2));
      assertEquals(Arrays.asList("page-4", "page-3"), ids(first.getData()));
      assertTrue(first.getNextCursor().endsWith("="), first.getNextCursor());
      OrderPage second = client.orders().list(ListOrdersParams.all().withLimit(2).withCursor(first.getNextCursor()));
      assertEquals(Arrays.asList("page-2", "page-1"), ids(second.getData()));
      assertEquals("/v1/orders?limit=2&cursor=" + first.getNextCursor().replace("=", "%3D").replace("+", "%2B").replace("/", "%2F"), api.last().url);

      assertEquals(Arrays.asList("page-4", "page-3", "page-2", "page-1", "page-0"), ids(client.orders().listAll(ListOrdersParams.all().withLimit(2))));
      client.orders().cancel("page-0");
      assertEquals(Arrays.asList("page-0"), ids(client.orders().listAll(ListOrdersParams.all().withStatus(OrderStatus.CANCELLED))));
      assertEquals(5, ids(client.orders().listAll(null)).size());
    }

    @Test
    void refusesAnOrderIdThatCantTravelInThePath() {
      for (String id : new String[] {"", ".", "..", "a/b", "x?y", "ö", "a".repeat(65), null}) {
        assertThrows(IllegalArgumentException.class, () -> client.orders().get(id), String.valueOf(id));
      }
      assertEquals(0, api.requests.size());
    }

    private List<String> ids(Iterable<Order> orders) {
      List<String> ids = new ArrayList<>();
      for (Order o : orders) ids.add(o.getClientOrderId());
      return ids;
    }
  }

  @Nested
  class ErrorsAndRetries {
    @Test
    void throwsTheApisCodeAndMessage() {
      TwoPayApiException e = apiError(() -> client.quotes().create(new QuoteRequest(Side.BUY, "17.001", Network.TRC20)));
      assertEquals(400, e.getStatus());
      assertEquals(ErrorCode.VALIDATION_ERROR, e.getErrorCode());
      assertEquals("amount: malformed", e.getMessage());
      assertEquals("sandbox", e.getEnvironment());
      assertTrue(e.getRequestId().startsWith("req_"));
    }

    @Test
    void keepsACodeItDoesNotKnow() {
      api.faults.add(MockApi.Fault.on("GET /v1/account").status(418, "NEW_CODE"));
      TwoPayApiException e = apiError(() -> client.account().get());
      assertEquals("NEW_CODE", e.getCode());
      assertEquals(ErrorCode.UNKNOWN, e.getErrorCode());
    }

    @Test
    void retriesAReadAfterAServerErrorSigningItAgain() {
      api.faults.add(MockApi.Fault.on("GET /v1/rates").status(503, "SERVICE_UNAVAILABLE"));
      assertFalse(client.rates().get().isOrdersPaused());
      assertEquals(2, api.requests.size());
      assertNotEquals(api.requests.get(0).header("x-signature"), api.requests.get(1).header("x-signature"));
    }

    @Test
    void doesNotRetryAQuoteAfterAServerErrorButDoesAfter429AndRateUnavailable() {
      api.faults.add(MockApi.Fault.on("POST /v1/quotes").status(500, "INTERNAL_ERROR"));
      TwoPayApiException e = apiError(() -> client.quotes().create(QuoteRequest.buy(new BigDecimal("100.00"), Network.TRC20)));
      assertEquals(500, e.getStatus());
      assertEquals(1, api.requests.size());

      api.faults.add(MockApi.Fault.on("POST /v1/quotes").status(429, "RATE_LIMITED").header("Retry-After", "0"));
      api.faults.add(MockApi.Fault.on("POST /v1/quotes").status(503, "RATE_UNAVAILABLE"));
      assertNotNull(client.quotes().create(QuoteRequest.buy(new BigDecimal("100.00"), Network.TRC20)).getId());
      assertEquals(4, api.requests.size());
    }

    @Test
    void doesNotWaitLongerThan30SecondsForRetryAfter() {
      api.faults.add(MockApi.Fault.on("GET /v1/rates").status(429, "RATE_LIMITED").header("Retry-After", "120"));
      long started = System.nanoTime();
      assertEquals(429, apiError(() -> client.rates().get()).getStatus());
      assertTrue(System.nanoTime() - started < 5_000_000_000L);
      assertEquals(1, api.requests.size());
    }

    @Test
    void stopsAfterMaxRetries() {
      api.faults.add(MockApi.Fault.on("GET /v1/account").status(503, "SERVICE_UNAVAILABLE").times(10));
      TwoPayApiException e = apiError(() -> client.account().get(RequestOptions.defaults().withMaxRetries(1)));
      assertEquals(503, e.getStatus());
      assertEquals(2, api.requests.size());
    }

    @Test
    void retriesAnOrderWhoseAnswerWasLostAndGetsTheOneOrderBack() {
      Quote quote = client.quotes().create(QuoteRequest.buy(new BigDecimal("300.00"), Network.TRC20));
      api.faults.add(MockApi.Fault.on("POST /v1/orders").drop("after"));
      Order order = client.orders().create(OrderRequest.buy(quote.getId(), "lost-1", TRON_WALLET));
      assertTrue(order.getLastResponse().isIdempotentReplayed());
      assertEquals(1, api.orderCount());
    }

    @Test
    void doesNotResendAPaymentNoticeWhoseAnswerWasLost() {
      Order order = placeBuy("pay-lost");
      api.faults.add(MockApi.Fault.on("POST /v1/orders/").drop("after"));
      TwoPayConnectionException e = assertThrows(TwoPayConnectionException.class, () -> client.orders().submitPayment(order.getId(), PaymentRequest.reference("FT-9")));
      assertFalse(e.isTimedOut());
      assertEquals(OrderStatus.PAYMENT_SUBMITTED, client.orders().get(order.getId()).getStatus());
    }

    @Test
    void timesOut() {
      api.faults.add(MockApi.Fault.on("GET /v1/rates").delay(1_000));
      TwoPayConnectionException e = assertThrows(TwoPayConnectionException.class,
          () -> client.rates().get(RequestOptions.defaults().withTimeout(Duration.ofMillis(150)).withMaxRetries(0)));
      assertTrue(e.isTimedOut());
    }

    @Test
    void keepsTheStatusOfAnAnswerThatIsNotTheApisJson() {
      api.faults.add(MockApi.Fault.on("GET /v1/account").raw(502, "<html>Bad gateway</html>").times(3));
      TwoPayApiException e = apiError(() -> client.account().get());
      assertEquals(502, e.getStatus());
      assertEquals("HTTP_502", e.getCode());
      assertEquals("<html>Bad gateway</html>", e.getMessage());
    }

    @Test
    void readsTheAccount() {
      Account account = client.account().get();
      assertEquals("Mock Bank", account.getName());
      assertEquals(api.apiKey, account.getKeys().get(0).getId());
      assertNull(account.getKeys().get(0).getLastUsedAt());
    }
  }

  @Nested
  class WebhookDelivery {
    @Test
    void receivesTheSignedPingThatWebhooksTestSendsAndVerifiesIt() throws IOException {
      List<WebhookEvent> received = new CopyOnWriteArrayList<>();
      String secret = api.webhookSecret;
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext("/hooks/2pay", ex -> {
        byte[] body = ex.getRequestBody().readAllBytes();
        try {
          Map<String, List<String>> headers = ex.getRequestHeaders();
          received.add(Webhooks.verify(body, headers, secret));
          ex.sendResponseHeaders(204, -1);
        } catch (TwoPayWebhookException e) {
          ex.sendResponseHeaders(400, -1);
        }
        ex.close();
      });
      server.start();
      try {
        WebhookTestResult noUrl = client.webhooks().test();
        assertFalse(noUrl.isDelivered());
        assertNull(noUrl.getStatus());
        api.webhookUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/hooks/2pay";
        WebhookTestResult result = client.webhooks().test();
        assertTrue(result.isDelivered());
        assertEquals(Integer.valueOf(204), result.getStatus());
        assertNull(result.getError());
        assertEquals(1, received.size());
        assertTrue(received.get(0).isPing());
        api.webhookSecret = "whsec_rotated";
        WebhookTestResult refused = client.webhooks().test();
        assertFalse(refused.isDelivered());
        assertEquals(Integer.valueOf(400), refused.getStatus());
        assertEquals("", api.last().body);
      } finally {
        server.stop(0);
      }
    }
  }
}
