# 2Pay SDK for .NET

The official client of the [2Pay B2B API](https://app.2pay.az/docs): buy and sell stablecoins
(USDT, USDC) for AZN from your own servers. It signs every request, retries what is safe to retry, keeps
orders idempotent, verifies webhooks and gives you typed results and typed exceptions.

- .NET 8 or newer, no dependencies outside the framework. Thread-safe, async throughout.
- Written for API version **1.9.0** (`SdkInfo.ApiVersion`); the full reference is at
  [app.2pay.az/docs](https://app.2pay.az/docs).

```bash
dotnet add package TwoPay.Sdk
```

> Keep the API secret on your servers. Never ship it in a browser, a mobile app or a
> repository: load it from a secrets manager or configuration.

## Quick start

```csharp
using TwoPay.Sdk;

// A tp_test_ key talks to the sandbox (https://api-sandbox.2pay.az), a tp_live_ key to the
// live API (https://api.2pay.az). Nothing else to configure. Make one client and keep it.
using var twopay = new TwoPayClient(
    Environment.GetEnvironmentVariable("TWOPAY_API_KEY")!,
    Environment.GetEnvironmentVariable("TWOPAY_API_SECRET")!);

var rates = await twopay.Rates.GetAsync();
Console.WriteLine($"{rates.Buy.Rate} {string.Join(",", rates.BuyNetworks)} {rates.OrdersPaused}");

// 1. Lock a price for 5 minutes: a buy takes AZN, a sell takes USDT.
var quote = await twopay.Quotes.CreateAsync(QuoteRequest.ForBuy(1700.00m, Network.TRC20));

// 2. Place the order with your own id. Repeating the call with the same clientOrderId and
//    quote returns the same order, so a retry never buys twice.
var order = await twopay.Orders.CreateAsync(
    OrderRequest.ForBuy(quote.Id, "inv-20261215-0042", "TQeQCrrsKMjjGHopKt2rGajrLTMzNJFRYw"));
var pay = order.PaymentInstructions; // bank account and reference to pay with

// 3. After you paid: report the bank transfer reference (buy) or the transaction hash (sell).
await twopay.Orders.SubmitPaymentAsync(order.Id, PaymentRequest.ForReference("FT2610150042"));

// 4. A 2Pay operator checks the payment; follow it with webhooks (below) or by reading it.
var latest = await twopay.Orders.GetAsync("inv-20261215-0042"); // 2Pay id or your clientOrderId
```

A sell is the same with `QuoteRequest.ForSell(usdt, network)`, `OrderRequest.ForSell(quoteId,
clientOrderId)` and `PaymentRequest.ForTxHash(hash)` in step 3. `PaymentInstructions` gives
the exact USDT amount and 2Pay's deposit address; do not send while `Paused` is `true`.

## Stablecoins

A quote without an asset trades USDT, as before. USDC (Circle) is open to your company once
2Pay opens it (in the sandbox, always); `rates.Assets` lists every stablecoin you can trade now,
each with its own prices, fees, minimums and networks:

```csharp
var usdc = rates.FindAsset(Asset.USDC);
if (usdc is not null && usdc.BuyNetworks.Contains(Network.BEP20))
{
    var q = await twopay.Quotes.CreateAsync(QuoteRequest.ForBuy(Asset.USDC, 1700.00m, Network.BEP20));
    // q.Asset == Asset.USDC; q.Receive.Currency == Currency.USDC; the order carries it too.
}
```

USDC is not on TRC20, TON or Mantle (`UnsupportedNetwork`); a coin not open to you is
`UnsupportedAsset`.

With dependency injection, register one client as a singleton (it owns its `HttpClient`),
or pass `TwoPayClientOptions.HttpClient` from `IHttpClientFactory`:

```csharp
builder.Services.AddSingleton(_ => new TwoPayClient(new TwoPayClientOptions
{
    ApiKey = builder.Configuration["TwoPay:ApiKey"]!,
    ApiSecret = builder.Configuration["TwoPay:ApiSecret"]!,
}));
```

## Every call

| Call | API |
|---|---|
| `twopay.Rates.GetAsync()` | `GET /v1/rates` |
| `twopay.Quotes.CreateAsync(QuoteRequest)` | `POST /v1/quotes` |
| `twopay.Orders.CreateAsync(OrderRequest)` | `POST /v1/orders` |
| `twopay.Orders.GetAsync(idOrClientOrderId)` | `GET /v1/orders/{id}` |
| `twopay.Orders.ListAsync(ListOrdersOptions?)` | `GET /v1/orders` (one page) |
| `twopay.Orders.ListAllAsync(ListOrdersOptions?)` | every page, as an `IAsyncEnumerable<Order>` |
| `twopay.Orders.SubmitPaymentAsync(id, PaymentRequest)` | `POST /v1/orders/{id}/payment` |
| `twopay.Orders.CancelAsync(id)` | `POST /v1/orders/{id}/cancel` |
| `twopay.Account.GetAsync()` | `GET /v1/account` |
| `twopay.Webhooks.TestAsync()` | `POST /v1/webhooks/test` |
| `twopay.Sandbox.SimulateAsync(id, SimulateRequest)` | `POST /v1/sandbox/orders/{id}/simulate` (sandbox only) |
| `twopay.GetOpenApiAsync()` | `GET /v1/openapi.yaml` |

Every call also takes `RequestOptions` and a `CancellationToken`:

```csharp
await foreach (var o in twopay.Orders.ListAllAsync(new ListOrdersOptions { Status = OrderStatus.Completed }, cancellationToken: ct))
{
    Console.WriteLine($"{o.Reference} {o.Receive.Amount}");
}
```

Amounts are `decimal` (as the API sends them, never `double`), times `DateTimeOffset`, and a
property is nullable exactly where the API may leave it out or send null. Enums read a value
this SDK version does not know as `Unknown` instead of failing. Every result carries the
answer's details in `LastResponse`: `Status`, `RequestId` (quote it to 2Pay support),
`Environment` and, for `Orders.CreateAsync`, `IdempotentReplayed`.

## Errors

The API's errors are `TwoPayApiException` with the HTTP status, the stable code and an
English message:

```csharp
try
{
    await twopay.Orders.CreateAsync(OrderRequest.ForBuy(quoteId, clientOrderId, wallet));
}
catch (TwoPayApiException e)
{
    switch (e.ErrorCode)
    {
        case ErrorCode.QuoteExpired: /* make a new quote */ break;
        case ErrorCode.InvalidAddress: /* e.Message says why the wallet was refused */ break;
        case ErrorCode.LimitExceeded: /* the daily limit is used up */ break;
        case ErrorCode.OrdersPaused: /* 2Pay paused new orders for now */ break;
        default: logger.LogError("{Status} {Code} {Message} {RequestId}", e.Status, e.Code, e.Message, e.RequestId); break;
    }
}
catch (TwoPayConnectionException e)
{
    // No answer (network or timeout, e.TimedOut). Orders.CreateAsync is safe to call again as it is.
}
```

`ErrorCode` lists every code (`Unknown` for a newer one; `Code` keeps the text). A wrong
argument (an empty key, an order id that can't be one) throws `ArgumentException` before
anything is sent; your own `CancellationToken` throws `OperationCanceledException`.

## Retries and timeouts

- Each attempt is signed again with a fresh timestamp: the API accepts every signature once.
- Reads and `Orders.CreateAsync` (idempotent on `clientOrderId`) are retried after a
  connection failure, a timeout and HTTP 500, 502, 503 and 504. Every call is retried after
  `429 RATE_LIMITED` and `503 RATE_UNAVAILABLE`, which are refused before anything happens.
- A payment notice, cancel, quote or sandbox action whose answer was lost is **not** sent
  again: read the order to see where it stands.
- Defaults: 2 retries with backoff, 30 seconds per attempt. Both can be set on the client and
  per call:

```csharp
var twopay = new TwoPayClient(new TwoPayClientOptions { ApiKey = key, ApiSecret = secret, MaxRetries = 3, Timeout = TimeSpan.FromSeconds(15) });
await twopay.Orders.GetAsync(id, new RequestOptions { Timeout = TimeSpan.FromSeconds(5), MaxRetries = 0 }, ct);
```

## Webhooks

2Pay POSTs a signed `order.updated` event when one of your orders is created, changes
status, or has its deposit address paused or resumed. Verify it with the **raw** body,
before any JSON parsing. With ASP.NET Core minimal APIs:

```csharp
app.MapPost("/webhooks/2pay", async (HttpRequest request) =>
{
    using var buffer = new MemoryStream();
    await request.Body.CopyToAsync(buffer);
    WebhookEvent evt;
    try
    {
        evt = TwoPayWebhooks.Verify(buffer.ToArray(), name => request.Headers[name], webhookSecret);
    }
    catch (TwoPayWebhookException e)
    {
        return Results.BadRequest(e.Reason.ToString());
    }
    // Deliveries can repeat and arrive out of order: deduplicate on evt.Id, and trust the
    // order's status and UpdatedAt.
    if (evt.IsOrderUpdated)
    {
        var order = evt.Data.Order!;
        Console.WriteLine($"{order.ClientOrderId} {evt.Data.Status} {evt.Data.Change}");
    }
    return Results.NoContent();
});
```

`TwoPayWebhooks.Verify` checks the `X-2Pay-Signature` HMAC in constant time and that
`X-2Pay-Timestamp` is within 5 minutes. It takes the headers as a lookup function or as
name/value pairs in any letter case, and the body as bytes or text. `twopay.Webhooks.TestAsync()`
sends a signed `ping` to check your endpoint.

## Sandbox

```csharp
using var sandbox = new TwoPayClient("tp_test_…", "tps_…");
await sandbox.Sandbox.SimulateAsync(orderId, SimulateRequest.Complete());           // or wait ~30 s
await sandbox.Sandbox.SimulateAsync(orderId, SimulateRequest.Reject("Name does not match"));
await sandbox.Sandbox.SimulateAsync(sellId, SimulateRequest.Complete(500m));         // underpaid sell
await sandbox.Sandbox.SimulateAsync(sellId, SimulateRequest.PauseDeposit());         // and ResumeDeposit()
```

The sandbox gives test payment details only: never pay them. `Sandbox.SimulateAsync` refuses a
live key without sending anything.

## Signing yourself

`TwoPaySigning` is public for your own HTTP stack or tests:
`TwoPaySigning.SignedHeaders(apiKey, apiSecret, DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), "GET", "/v1/rates", default)`.

## Options

| `TwoPayClientOptions` | Default | |
|---|---|---|
| `ApiKey`, `ApiSecret` | required | `tp_live_…`/`tp_test_…` and `tps_…` |
| `Environment` | from the key | `TwoPayEnvironment.Live` or `TwoPayEnvironment.Sandbox` |
| `BaseUrl` | the environment's | an origin, e.g. a local mock `http://localhost:8080` |
| `Timeout` | 30 seconds | per attempt |
| `MaxRetries` | `2` | `0` turns retries off |
| `HttpClient` | its own | yours (e.g. from `IHttpClientFactory`); it should not follow redirects |
| `UserAgent` | | appended to `2pay-sdk-dotnet/<version>` |

## Development

```bash
dotnet test            # .NET 10 SDK; the tests run on .NET 8 and .NET 10
dotnet pack src/TwoPay.Sdk -c Release
# against a real sandbox (or a local stack with TWOPAY_SANDBOX_BASE_URL):
TWOPAY_SANDBOX_API_KEY=tp_test_… TWOPAY_SANDBOX_API_SECRET=tps_… \
  dotnet test -- --filter-class TwoPay.Sdk.Tests.SandboxE2ETests
```

The tests run against an in-process API that checks signatures like 2Pay's gateway does,
check the shared signing vectors in `../testdata` (which the Go backend checks too), and
compare every operation, enum and model (with its nullability) with
`openapi/openapi.yaml`.

MIT licensed.
