package az.twopay.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import az.twopay.sdk.model.ListOrdersParams;
import az.twopay.sdk.model.Network;
import az.twopay.sdk.model.Order;
import az.twopay.sdk.model.OrderRequest;
import az.twopay.sdk.model.OrderStatus;
import az.twopay.sdk.model.PaymentRequest;
import az.twopay.sdk.model.Quote;
import az.twopay.sdk.model.QuoteRequest;
import az.twopay.sdk.model.Rates;
import az.twopay.sdk.model.Side;
import az.twopay.sdk.model.SimulateRequest;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * End to end against a real 2Pay sandbox: https://api-sandbox.2pay.az, or a local stack. Skipped
 * unless a sandbox key is set:
 *
 * <pre>
 * TWOPAY_SANDBOX_API_KEY=tp_test_… TWOPAY_SANDBOX_API_SECRET=tps_… \
 * [TWOPAY_SANDBOX_BASE_URL=http://localhost:8080] mvn test -Dtest=SandboxE2ETest
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "TWOPAY_SANDBOX_API_KEY", matches = "tp_test_.+")
@EnabledIfEnvironmentVariable(named = "TWOPAY_SANDBOX_API_SECRET", matches = ".+")
class SandboxE2ETest {
  private static final String RUN = "sdk-java-" + Long.toString(System.currentTimeMillis(), 36);
  private static final String EVM = "0x52908400098527886E0F7030069857D2E4169EE7";
  /** A receiving wallet that passes the offline checks, per network family. */
  private static final Map<Network, String> WALLETS = new EnumMap<>(Network.class);

  static {
    WALLETS.put(Network.TRC20, "TQeQCrrsKMjjGHopKt2rGajrLTMzNJFRYw");
    for (Network n : Arrays.asList(Network.BEP20, Network.ERC20, Network.ARBITRUM, Network.AVAXC, Network.MANTLE)) WALLETS.put(n, EVM);
  }

  private static TwoPayClient client;

  @BeforeAll
  static void connect() {
    client = builder(System.getenv("TWOPAY_SANDBOX_API_SECRET")).build();
  }

  private static TwoPayClient.Builder builder(String secret) {
    TwoPayClient.Builder b = TwoPayClient.builder().apiKey(System.getenv("TWOPAY_SANDBOX_API_KEY")).apiSecret(secret);
    String base = System.getenv("TWOPAY_SANDBOX_BASE_URL");
    if (base != null && !base.isEmpty()) b.baseUrl(base);
    return b;
  }

  private static Network buyNetwork() {
    return client.rates().get().getBuyNetworks().stream().filter(WALLETS::containsKey).findFirst().orElseThrow(IllegalStateException::new);
  }

  private static String txHashFor(Network network) {
    byte[] bytes = new byte[32];
    new SecureRandom().nextBytes(bytes);
    StringBuilder hex = new StringBuilder();
    for (byte b : bytes) hex.append(String.format("%02x", b));
    return network == Network.TRC20 || network == Network.TON ? hex.toString() : "0x" + hex;
  }

  private static Order place(Network network, String suffix) {
    Quote quote = client.quotes().create(QuoteRequest.buy(new BigDecimal("50.00"), network));
    return client.orders().create(OrderRequest.buy(quote.getId(), RUN + ":" + suffix, WALLETS.get(network)));
  }

  @Test
  void isTheSandbox() {
    Rates rates = client.rates().get();
    assertEquals("sandbox", rates.getLastResponse().getEnvironment());
    assertFalse(rates.getBuyNetworks().isEmpty());
    assertTrue(client.account().get().getKeys().stream().anyMatch(k -> k.getId().equals(System.getenv("TWOPAY_SANDBOX_API_KEY"))));
  }

  @Test
  void buysQuoteOrderReplayPaymentNoticeSimulatedCompletion() {
    Network network = buyNetwork();
    Quote quote = client.quotes().create(QuoteRequest.buy(new BigDecimal("100.00"), network));
    String clientOrderId = RUN + ":buy";
    Order order = client.orders().create(OrderRequest.buy(quote.getId(), clientOrderId, WALLETS.get(network)));
    assertEquals(OrderStatus.PENDING_PAYMENT, order.getStatus());
    assertEquals(Side.BUY, order.getSide());
    Order replay = client.orders().create(OrderRequest.buy(quote.getId(), clientOrderId, WALLETS.get(network)));
    assertEquals(order.getId(), replay.getId());
    assertTrue(replay.getLastResponse().isIdempotentReplayed());

    client.orders().submitPayment(clientOrderId, PaymentRequest.reference("FT " + RUN));
    Order done = client.sandbox().simulate(order.getId(), SimulateRequest.complete());
    assertEquals(OrderStatus.COMPLETED, done.getStatus());
    assertNotNull(done.getPayoutTxHash());
    assertEquals(OrderStatus.COMPLETED, client.orders().get(clientOrderId).getStatus());
  }

  @Test
  void sellsAndIsPaidForTheUsdtThatArrived() {
    Network network = client.rates().get().getSellNetworks().stream().filter(n -> n != Network.SOL).findFirst().orElse(null);
    if (network == null) return;
    Quote quote = client.quotes().create(QuoteRequest.sell(new BigDecimal("60"), network));
    Order order = client.orders().create(OrderRequest.sell(quote.getId(), RUN + ":sell"));
    assertEquals("crypto_deposit", order.getPaymentInstructions().getMethod());
    client.orders().submitPayment(order.getId(), PaymentRequest.txHash(txHashFor(network)));
    Order done = client.sandbox().simulate(order.getId(), SimulateRequest.complete(new BigDecimal("40")));
    assertEquals(OrderStatus.COMPLETED, done.getStatus());
    assertTrue(done.getPayout().isAdjusted());
  }

  @Test
  void cancelsRejectsExpiresAndPagesThroughTheOrders() {
    Network network = buyNetwork();
    Order a = place(network, "cancel");
    assertEquals(OrderStatus.CANCELLED, client.orders().cancel(a.getId()).getStatus());
    TwoPayApiException e = assertThrows(TwoPayApiException.class, () -> client.orders().cancel(a.getId()));
    assertEquals(409, e.getStatus());
    assertEquals(ErrorCode.ORDER_NOT_CANCELLABLE, e.getErrorCode());

    Order b = place(network, "reject");
    client.orders().submitPayment(b.getId(), PaymentRequest.reference("FT reject"));
    assertEquals("Ödəyicinin adı uyğun gəlmir", client.sandbox().simulate(b.getId(), SimulateRequest.reject("Ödəyicinin adı uyğun gəlmir")).getRejectionReason());

    Order c = place(network, "expire");
    assertEquals(OrderStatus.EXPIRED, client.sandbox().simulate(c.getId(), SimulateRequest.expire()).getStatus());

    List<String> mine = new ArrayList<>();
    for (Order o : client.orders().listAll(ListOrdersParams.all().withLimit(2))) {
      if (o.getClientOrderId().startsWith(RUN + ":") && !o.getClientOrderId().endsWith(":buy") && !o.getClientOrderId().endsWith(":sell")) mine.add(o.getClientOrderId());
      if (mine.size() >= 3) break;
    }
    assertEquals(Arrays.asList(RUN + ":expire", RUN + ":reject", RUN + ":cancel"), mine);
  }

  @Test
  void isRefusedWithAWrongSecret() {
    TwoPayClient wrong = builder("tps_wrong").build();
    TwoPayApiException e = assertThrows(TwoPayApiException.class, () -> wrong.rates().get());
    assertEquals(401, e.getStatus());
    assertEquals(ErrorCode.INVALID_SIGNATURE, e.getErrorCode());
  }

  @Test
  void reportsTheWebhookTest() {
    assertNotNull(client.webhooks().test().getLastResponse());
  }
}
