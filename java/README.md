# 2Pay SDK for Java

The official client of the [2Pay B2B API](https://app.2pay.az/docs): buy and sell stablecoins
(USDT, USDC) for AZN from your own servers. It signs every request, retries what is safe to retry, keeps
orders idempotent, verifies webhooks and gives you typed results and typed exceptions.

- Java 11 or newer (`java.net.http`), one dependency: Jackson databind. Thread-safe.
- Written for API version **1.9.0** (`Version.API_VERSION`); the full reference is at
  [app.2pay.az/docs](https://app.2pay.az/docs).

```xml
<dependency>
  <groupId>az.2pay</groupId>
  <artifactId>twopay-sdk</artifactId>
  <version>1.1.0</version>
</dependency>
```

Gradle: `implementation("az.2pay:twopay-sdk:1.1.0")`.

> Keep the API secret on your servers. Never ship it in a browser, a mobile app or a
> repository: load it from a secrets manager or an environment variable.

## Quick start

```java
import az.twopay.sdk.TwoPayClient;
import az.twopay.sdk.model.*;
import java.math.BigDecimal;

// A tp_test_ key talks to the sandbox (https://api-sandbox.2pay.az), a tp_live_ key to the
// live API (https://api.2pay.az). Nothing else to configure. Make one client and keep it.
TwoPayClient twopay = TwoPayClient.builder()
    .apiKey(System.getenv("TWOPAY_API_KEY"))
    .apiSecret(System.getenv("TWOPAY_API_SECRET"))
    .build();

Rates rates = twopay.rates().get();
System.out.println(rates.getBuy().getRate() + " " + rates.getBuyNetworks() + " " + rates.isOrdersPaused());

// 1. Lock a price for 5 minutes: a buy takes AZN, a sell takes USDT.
Quote quote = twopay.quotes().create(QuoteRequest.buy(new BigDecimal("1700.00"), Network.TRC20));

// 2. Place the order with your own id. Repeating the call with the same clientOrderId and
//    quote returns the same order, so a retry never buys twice.
Order order = twopay.orders().create(
    OrderRequest.buy(quote.getId(), "inv-20261215-0042", "TQeQCrrsKMjjGHopKt2rGajrLTMzNJFRYw"));
PaymentInstructions pay = order.getPaymentInstructions(); // bank account and reference to pay with

// 3. After you paid: report the bank transfer reference (buy) or the transaction hash (sell).
twopay.orders().submitPayment(order.getId(), PaymentRequest.reference("FT2610150042"));

// 4. A 2Pay operator checks the payment; follow it with webhooks (below) or by reading it.
Order latest = twopay.orders().get("inv-20261215-0042"); // 2Pay id or your clientOrderId
```

A sell is the same with `QuoteRequest.sell(usdt, network)`, `OrderRequest.sell(quoteId,
clientOrderId)` and `PaymentRequest.txHash(hash)` in step 3. `getPaymentInstructions()`
gives the exact USDT amount and 2Pay's deposit address; do not send while `isPaused()`.

## Stablecoins

A quote without an asset trades USDT, as before. USDC (Circle) is open to your company once
2Pay opens it (in the sandbox, always); `rates.getAssets()` lists every stablecoin you can trade
now, each with its own prices, fees, minimums and networks:

```java
rates.findAsset(Asset.USDC)
    .filter(usdc -> usdc.getBuyNetworks().contains(Network.BEP20))
    .ifPresent(usdc -> {
      Quote q = twopay.quotes().create(QuoteRequest.buy(Asset.USDC, new BigDecimal("1700.00"), Network.BEP20));
      // q.getAsset() == Asset.USDC; q.getReceive().getCurrency() == Currency.USDC; the order carries it too.
    });
```

USDC is not on TRC20, TON or Mantle (`UNSUPPORTED_NETWORK`); a coin not open to you is
`UNSUPPORTED_ASSET`.

## Every call

| Call | API |
|---|---|
| `twopay.rates().get()` | `GET /v1/rates` |
| `twopay.quotes().create(QuoteRequest)` | `POST /v1/quotes` |
| `twopay.orders().create(OrderRequest)` | `POST /v1/orders` |
| `twopay.orders().get(idOrClientOrderId)` | `GET /v1/orders/{id}` |
| `twopay.orders().list(ListOrdersParams)` | `GET /v1/orders` (one page) |
| `twopay.orders().listAll(ListOrdersParams)` | every page, as an `Iterable<Order>` |
| `twopay.orders().submitPayment(id, PaymentRequest)` | `POST /v1/orders/{id}/payment` |
| `twopay.orders().cancel(id)` | `POST /v1/orders/{id}/cancel` |
| `twopay.account().get()` | `GET /v1/account` |
| `twopay.webhooks().test()` | `POST /v1/webhooks/test` |
| `twopay.sandbox().simulate(id, SimulateRequest)` | `POST /v1/sandbox/orders/{id}/simulate` (sandbox only) |
| `twopay.openApi()` | `GET /v1/openapi.yaml` |

```java
for (Order o : twopay.orders().listAll(ListOrdersParams.all().withStatus(OrderStatus.COMPLETED))) {
  System.out.println(o.getReference() + " " + o.getReceive().getAmount());
}
```

Amounts are `BigDecimal` (as the API sends them, never `double`), times `Instant`. Enums
read a value this SDK version does not know as `UNKNOWN` instead of failing. Every result
carries the answer's details in `getLastResponse()`: `getStatus()`, `getRequestId()` (quote
it to 2Pay support), `getEnvironment()` and, for `orders().create`, `isIdempotentReplayed()`.

## Errors

All exceptions are unchecked and extend `TwoPayException`. The API's errors are
`TwoPayApiException` with the HTTP status, the stable code and an English message:

```java
try {
  twopay.orders().create(OrderRequest.buy(quoteId, clientOrderId, wallet));
} catch (TwoPayApiException e) {
  switch (e.getErrorCode()) {
    case QUOTE_EXPIRED:   /* make a new quote */ break;
    case INVALID_ADDRESS: /* e.getMessage() says why the wallet was refused */ break;
    case LIMIT_EXCEEDED:  /* the daily limit is used up */ break;
    case ORDERS_PAUSED:   /* 2Pay paused new orders for now */ break;
    default: log.error("{} {} {} {}", e.getStatus(), e.getCode(), e.getMessage(), e.getRequestId());
  }
} catch (TwoPayConnectionException e) {
  // No answer (network or timeout, e.isTimedOut()). orders().create is safe to call again as it is.
}
```

`ErrorCode` lists every code (`UNKNOWN` for a newer one; `getCode()` keeps the text). A wrong
argument (an empty key, an order id that can't be one) throws `IllegalArgumentException`
before anything is sent.

## Retries and timeouts

- Each attempt is signed again with a fresh timestamp: the API accepts every signature once.
- Reads and `orders().create` (idempotent on `clientOrderId`) are retried after a connection
  failure, a timeout and HTTP 500, 502, 503 and 504. Every call is retried after
  `429 RATE_LIMITED` and `503 RATE_UNAVAILABLE`, which are refused before anything happens.
- A payment notice, cancel, quote or sandbox action whose answer was lost is **not** sent
  again: read the order to see where it stands.
- Defaults: 2 retries with backoff, 30 seconds per attempt. Both can be set on the client and
  per call:

```java
TwoPayClient twopay = TwoPayClient.builder().apiKey(key).apiSecret(secret)
    .maxRetries(3).timeout(Duration.ofSeconds(15)).build();
twopay.orders().get(id, RequestOptions.defaults().withTimeout(Duration.ofSeconds(5)).withMaxRetries(0));
```

## Webhooks

2Pay POSTs a signed `order.updated` event when one of your orders is created, changes
status, or has its deposit address paused or resumed. Verify it with the **raw** body,
before any JSON parsing. With Spring:

```java
@PostMapping("/webhooks/2pay")
ResponseEntity<String> webhook(@RequestBody byte[] body, @RequestHeader HttpHeaders headers) {
  WebhookEvent event;
  try {
    event = Webhooks.verify(body, headers::getFirst, webhookSecret);
  } catch (TwoPayWebhookException e) {
    return ResponseEntity.badRequest().body(e.getReason().name());
  }
  // Deliveries can repeat and arrive out of order: deduplicate on event.getId(), and trust
  // the order's status and updatedAt.
  if (event.isOrderUpdated()) {
    Order order = event.getData().getOrder();
    System.out.println(order.getClientOrderId() + " " + event.getData().getStatus() + " " + event.getData().getChange());
  }
  return ResponseEntity.noContent().build();
}
```

`Webhooks.verify` checks the `X-2Pay-Signature` HMAC in constant time and that
`X-2Pay-Timestamp` is within 5 minutes. It takes the headers as a lookup function
(`request::getHeader` in a servlet) or a map in any letter case. `twopay.webhooks().test()`
sends a signed `ping` to check your endpoint.

## Sandbox

```java
TwoPayClient sandbox = TwoPayClient.builder().apiKey("tp_test_…").apiSecret("tps_…").build();
sandbox.sandbox().simulate(orderId, SimulateRequest.complete());          // or wait ~30 s
sandbox.sandbox().simulate(orderId, SimulateRequest.reject("Name does not match"));
sandbox.sandbox().simulate(sellId, SimulateRequest.complete(new BigDecimal("500"))); // underpaid sell
sandbox.sandbox().simulate(sellId, SimulateRequest.pauseDeposit());               // and resumeDeposit()
```

The sandbox gives test payment details only: never pay them. `sandbox().simulate` refuses a
live key without sending anything.

## Signing yourself

`Signing` is public for your own HTTP stack or tests:
`Signing.signedHeaders(apiKey, apiSecret, System.currentTimeMillis(), "GET", "/v1/rates", null)`.

## Options

| Builder | Default | |
|---|---|---|
| `apiKey`, `apiSecret` | required | `tp_live_…`/`tp_test_…` and `tps_…` |
| `environment` | from the key | `Environment.LIVE` or `Environment.SANDBOX` |
| `baseUrl` | the environment's | an origin, e.g. a local mock `http://localhost:8080` |
| `timeout` | 30 seconds | per attempt |
| `maxRetries` | `2` | `0` turns retries off |
| `httpClient` | its own | your `HttpClient` (proxy, executor); it should not follow redirects |
| `userAgent` | | appended to `2pay-sdk-java/<version>` |

## Development

```bash
mvn verify
# against a real sandbox (or a local stack with TWOPAY_SANDBOX_BASE_URL):
TWOPAY_SANDBOX_API_KEY=tp_test_… TWOPAY_SANDBOX_API_SECRET=tps_… mvn test -Dtest=SandboxE2ETest
```

The tests run against an in-process API that checks signatures like 2Pay's gateway does,
check the shared signing vectors in `../testdata` (which the Go backend checks too), and
compare every operation, enum and model with `openapi/openapi.yaml`.

MIT licensed.
