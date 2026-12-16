package az.twopay.sdk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import az.twopay.sdk.model.Account;
import az.twopay.sdk.model.ApiKey;
import az.twopay.sdk.model.Asset;
import az.twopay.sdk.model.AssetRates;
import az.twopay.sdk.model.Currency;
import az.twopay.sdk.model.Fees;
import az.twopay.sdk.model.ListOrdersParams;
import az.twopay.sdk.model.Money;
import az.twopay.sdk.model.Network;
import az.twopay.sdk.model.Order;
import az.twopay.sdk.model.OrderRequest;
import az.twopay.sdk.model.OrderStatus;
import az.twopay.sdk.model.PaymentInstructions;
import az.twopay.sdk.model.PaymentRequest;
import az.twopay.sdk.model.Payout;
import az.twopay.sdk.model.Quote;
import az.twopay.sdk.model.QuoteRequest;
import az.twopay.sdk.model.Rates;
import az.twopay.sdk.model.Side;
import az.twopay.sdk.model.SideRates;
import az.twopay.sdk.model.SimulateAction;
import az.twopay.sdk.model.SimulateRequest;
import az.twopay.sdk.model.WebhookChange;
import az.twopay.sdk.model.WebhookEvent;
import az.twopay.sdk.model.WebhookTestResult;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Ties the SDK to the API's own specification, openapi/openapi.yaml: the version
 * it was written for, every operation (method and path, and that the SDK's call sends it there),
 * every enum (error codes, networks, statuses, sandbox actions) and the fields of every type. A
 * change to the API fails here until the SDK follows it.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ContractTest {
  private static final JsonNode SPEC = read();
  private static final JsonNode SCHEMAS = SPEC.path("components").path("schemas");

  private static JsonNode read() {
    try {
      return new ObjectMapper(new YAMLFactory()).readTree(MockApi.OPENAPI_PATH.toFile());
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  private static List<String> strings(JsonNode array) {
    List<String> out = new ArrayList<>();
    array.forEach(n -> out.add(n.asText()));
    return out;
  }

  /** The API's values of an SDK enum: every constant but UNKNOWN, by its JSON name. */
  private static <E extends Enum<E>> List<String> values(Class<E> type) {
    List<String> out = new ArrayList<>();
    for (E constant : type.getEnumConstants()) {
      if (constant.name().equals("UNKNOWN")) continue;
      try {
        JsonProperty p = type.getField(constant.name()).getAnnotation(JsonProperty.class);
        out.add(p != null ? p.value() : constant.name());
      } catch (NoSuchFieldException e) {
        throw new IllegalStateException(e);
      }
    }
    return out;
  }

  /** JSON names of a model class's instance fields (lastResponse lives in ApiResource). */
  private static TreeSet<String> fields(Class<?> type) {
    TreeSet<String> out = new TreeSet<>();
    for (Field f : type.getDeclaredFields()) {
      if (Modifier.isStatic(f.getModifiers()) || Modifier.isTransient(f.getModifiers())) continue;
      JsonProperty p = f.getAnnotation(JsonProperty.class);
      out.add(p != null && !p.value().isEmpty() ? p.value() : f.getName());
    }
    return out;
  }

  @Test
  void isWrittenForTheApisCurrentVersion() {
    assertEquals(SPEC.path("info").path("version").asText(), Version.API_VERSION);
  }

  @Test
  void hasEveryOperationAtItsMethodAndPath() {
    Map<String, String> expected = new TreeMap<>();
    for (Map.Entry<String, JsonNode> path : SPEC.path("paths").properties()) {
      for (Map.Entry<String, JsonNode> op : path.getValue().properties()) {
        if (!Arrays.asList("get", "post", "put", "patch", "delete").contains(op.getKey())) continue;
        expected.put(op.getValue().path("operationId").asText(), op.getKey().toUpperCase() + " " + path.getKey());
      }
    }
    Map<String, String> actual = new TreeMap<>();
    for (Operation op : Operation.values()) actual.put(op.operationId(), op.method() + " " + op.path());
    assertEquals(expected, actual);
    // Reads may be repeated after an unknown outcome; of the writes only the idempotent order.
    for (Operation op : Operation.values()) assertEquals(op.method().equals("GET") || op == Operation.CREATE_ORDER, op.retrySafe(), op.operationId());
  }

  @Test
  void hasTheApisEnums() {
    assertEquals(strings(SCHEMAS.path("ErrorCode").path("enum")), values(ErrorCode.class));
    assertEquals(strings(SCHEMAS.path("Asset").path("enum")), values(Asset.class));
    assertEquals(strings(SCHEMAS.path("Network").path("enum")), values(Network.class));
    assertEquals(strings(SCHEMAS.path("Status").path("enum")), values(OrderStatus.class));
    assertEquals(strings(SCHEMAS.path("Side").path("enum")), values(Side.class));
    assertEquals(strings(SCHEMAS.path("Money").path("properties").path("currency").path("enum")), values(Currency.class));
    assertEquals(strings(SCHEMAS.path("SimulateInput").path("properties").path("action").path("enum")), values(SimulateAction.class));
    assertEquals(strings(SCHEMAS.path("WebhookEvent").path("properties").path("data").path("properties").path("change").path("enum")), values(WebhookChange.class));
    List<String> types = strings(SCHEMAS.path("WebhookEvent").path("properties").path("type").path("enum"));
    assertEquals(Arrays.asList(WebhookEvent.ORDER_UPDATED, WebhookEvent.PING), types);
  }

  static Stream<Arguments> models() {
    return Stream.of(
        Arguments.of("Money", Money.class),
        Arguments.of("Fees", Fees.class),
        Arguments.of("SideRates", SideRates.class),
        Arguments.of("AssetRates", AssetRates.class),
        Arguments.of("Rates", Rates.class),
        Arguments.of("QuoteInput", QuoteRequest.class),
        Arguments.of("Quote", Quote.class),
        Arguments.of("OrderInput", OrderRequest.class),
        Arguments.of("PaymentInput", PaymentRequest.class),
        Arguments.of("SimulateInput", SimulateRequest.class),
        Arguments.of("PaymentInstructions", PaymentInstructions.class),
        Arguments.of("Order", Order.class),
        Arguments.of("Payout", Payout.class),
        Arguments.of("ApiKey", ApiKey.class),
        Arguments.of("Account", Account.class),
        Arguments.of("WebhookTestResult", WebhookTestResult.class),
        Arguments.of("WebhookEvent", WebhookEvent.class));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("models")
  void typesEachSchemaWithItsFields(String schema, Class<?> type) {
    TreeSet<String> expected = new TreeSet<>();
    SCHEMAS.path(schema).path("properties").fieldNames().forEachRemaining(expected::add);
    assertTrue(!expected.isEmpty(), schema);
    assertEquals(expected, fields(type), schema + " vs " + type.getSimpleName());
  }

  @Test
  void typesTheWebhookEventsData() {
    TreeSet<String> expected = new TreeSet<>();
    SCHEMAS.path("WebhookEvent").path("properties").path("data").path("properties").fieldNames().forEachRemaining(expected::add);
    assertEquals(expected, fields(WebhookEvent.Data.class));
  }

  // Each SDK call goes to its operation's method and path, with a body exactly when the API takes one.

  private MockApi api;
  private TwoPayClient client;

  @BeforeAll
  void start() throws IOException {
    api = new MockApi();
    client = TwoPayClient.builder().apiKey(api.apiKey).apiSecret(api.apiSecret).baseUrl(api.url()).maxRetries(0).build();
  }

  @AfterAll
  void stop() {
    api.close();
  }

  private static Consumer<TwoPayClient> call(Operation op) {
    switch (op) {
      case GET_RATES: return c -> c.rates().get();
      case CREATE_QUOTE: return c -> c.quotes().create(QuoteRequest.buy(new BigDecimal("100.00"), Network.TRC20));
      case CREATE_ORDER: return c -> c.orders().create(OrderRequest.buy("3c8f5e2a-91d4-4b6e-a7f0-5d2e8c1b9a46", "c-1", "T"));
      case LIST_ORDERS: return c -> c.orders().list(ListOrdersParams.all());
      case GET_ORDER: return c -> c.orders().get("ord-1");
      case SUBMIT_PAYMENT: return c -> c.orders().submitPayment("ord-1", PaymentRequest.reference("FT-1"));
      case CANCEL_ORDER: return c -> c.orders().cancel("ord-1");
      case GET_ACCOUNT: return c -> c.account().get();
      case TEST_WEBHOOK: return c -> c.webhooks().test();
      case SIMULATE_ORDER: return c -> c.sandbox().simulate("ord-1", SimulateRequest.expire());
      case GET_OPEN_API: return TwoPayClient::openApi;
      default: throw new IllegalArgumentException(op.name());
    }
  }

  @ParameterizedTest
  @EnumSource(Operation.class)
  void eachCallGoesToItsMethodAndPath(Operation op) {
    int before = api.requests.size();
    try {
      call(op).accept(client);
    } catch (TwoPayApiException expectedForMissingOrders) {
      // 404 for an order that does not exist is fine: the request is what is checked.
    }
    List<MockApi.Recorded> sent = api.requests.subList(before, api.requests.size()).stream().collect(Collectors.toList());
    assertEquals(1, sent.size(), op.operationId());
    MockApi.Recorded r = sent.get(0);
    assertEquals(op.method() + " " + op.path().replace("{id}", "ord-1"), r.method + " " + r.url);
    boolean takesBody = Arrays.asList(Operation.CREATE_QUOTE, Operation.CREATE_ORDER, Operation.SUBMIT_PAYMENT, Operation.SIMULATE_ORDER).contains(op);
    assertEquals(takesBody, !r.body.isEmpty(), "a body exactly when the API takes one: " + op.operationId());
    if (takesBody) assertNotNull(r.header("content-type"));
  }
}
