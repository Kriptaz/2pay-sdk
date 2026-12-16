# 2Pay SDK for Node.js and TypeScript

The official client of the [2Pay B2B API](https://app.2pay.az/docs): buy and sell stablecoins
(USDT, USDC) for AZN from your own servers. It signs every request, retries what is safe to retry, keeps
orders idempotent, verifies webhooks and gives you typed results and typed errors.

- Node.js 20 or newer (ES modules and CommonJS), no runtime dependencies.
- Written for API version **1.9.0** (`API_VERSION`); the full reference is at
  [app.2pay.az/docs](https://app.2pay.az/docs).

```bash
npm install @2pay/sdk
```

> Keep the API secret on your servers. Never ship it in a browser, a mobile app or a
> repository: load it from a secrets manager or an environment variable.

## Quick start

```ts
import { TwoPay } from "@2pay/sdk";

// A tp_test_ key talks to the sandbox (https://api-sandbox.2pay.az), a tp_live_ key to
// the live API (https://api.2pay.az). Nothing else to configure.
const twopay = new TwoPay({
  apiKey: process.env.TWOPAY_API_KEY!,
  apiSecret: process.env.TWOPAY_API_SECRET!,
});

const rates = await twopay.rates.get();
console.log(rates.buy.rate, rates.buyNetworks, rates.ordersPaused);

// 1. Lock a price for 5 minutes: a buy takes AZN, a sell takes USDT, always as strings.
const quote = await twopay.quotes.create({ side: "buy", amount: "1700.00", network: "TRC20" });

// 2. Place the order with your own id. Repeating the call with the same clientOrderId and
//    quote returns the same order, so a retry never buys twice.
const order = await twopay.orders.create({
  quoteId: quote.id,
  clientOrderId: "inv-20261215-0042",
  walletAddress: "TQeQCrrsKMjjGHopKt2rGajrLTMzNJFRYw",
});
console.log(order.paymentInstructions); // bank account and reference to pay with

// 3. After you paid: report the bank transfer reference (buy) or the transaction hash (sell).
await twopay.orders.submitPayment(order.id, { reference: "FT2610150042" });

// 4. A 2Pay operator checks the payment; follow it with webhooks (below) or by reading it.
const latest = await twopay.orders.get("inv-20261215-0042"); // 2Pay id or your clientOrderId
```

A sell is the same with `side: "sell"`, `amount` in USDT, no `walletAddress`, and
`{ txHash }` in step 3. `paymentInstructions` gives the exact USDT amount and 2Pay's
deposit address; do not send while `paymentInstructions.paused` is `true`.

## Stablecoins

A quote without `asset` trades USDT, as before. USDC (Circle) is open to your company once
2Pay opens it (in the sandbox, always); `rates.assets` lists every stablecoin you can trade
now, each with its own prices, fees, minimums and networks:

```ts
const usdc = rates.assets.find((a) => a.asset === "USDC");
if (usdc?.buyNetworks.includes("BEP20")) {
  const quote = await twopay.quotes.create({ side: "buy", asset: "USDC", amount: "1700.00", network: "BEP20" });
  // quote.asset === "USDC"; quote.receive.currency === "USDC"; the order carries asset too.
}
```

USDC is not on TRC20, TON or Mantle (`UNSUPPORTED_NETWORK`); a coin not open to you is
`UNSUPPORTED_ASSET`.

## Every call

| Call | API |
|---|---|
| `twopay.rates.get()` | `GET /v1/rates` |
| `twopay.quotes.create({ side, asset?, amount, network })` | `POST /v1/quotes` |
| `twopay.orders.create({ quoteId, clientOrderId, walletAddress? })` | `POST /v1/orders` |
| `twopay.orders.get(idOrClientOrderId)` | `GET /v1/orders/{id}` |
| `twopay.orders.list({ status?, limit?, cursor? })` | `GET /v1/orders` (one page) |
| `twopay.orders.listAll({ status?, limit? })` | every page, as an async iterator |
| `twopay.orders.submitPayment(id, { reference } \| { txHash })` | `POST /v1/orders/{id}/payment` |
| `twopay.orders.cancel(id)` | `POST /v1/orders/{id}/cancel` |
| `twopay.account.get()` | `GET /v1/account` |
| `twopay.webhooks.test()` | `POST /v1/webhooks/test` |
| `twopay.sandbox.simulate(id, { action, ... })` | `POST /v1/sandbox/orders/{id}/simulate` (sandbox only) |
| `twopay.openApi()` | `GET /v1/openapi.yaml` |

```ts
for await (const order of twopay.orders.listAll({ status: "completed" })) {
  console.log(order.reference, order.receive.amount);
}
```

Every result carries the answer's details in `lastResponse` (left out of JSON):
`status`, `requestId` (quote it to 2Pay support), `environment` and, for
`orders.create`, `idempotentReplayed`.

## Errors

The API's errors are `TwoPayApiError` with the HTTP `status`, the stable `code` and an
English `message`:

```ts
import { TwoPayApiError, TwoPayConnectionError } from "@2pay/sdk";

try {
  await twopay.orders.create({ quoteId, clientOrderId, walletAddress });
} catch (err) {
  if (err instanceof TwoPayApiError) {
    switch (err.code) {
      case "QUOTE_EXPIRED":    /* make a new quote */ break;
      case "INVALID_ADDRESS":  /* err.message says why the wallet was refused */ break;
      case "LIMIT_EXCEEDED":   /* the daily limit is used up */ break;
      case "ORDERS_PAUSED":    /* 2Pay paused new orders for now */ break;
      default: console.error(err.status, err.code, err.message, err.requestId);
    }
  } else if (err instanceof TwoPayConnectionError) {
    // No answer (network or timeout). orders.create is safe to call again as it is.
  } else throw err;
}
```

`ERROR_CODES` lists every code. A wrong argument (an empty key, an order id that can't
be one) throws `TypeError` before anything is sent.

## Retries and timeouts

- Each attempt is signed again with a fresh timestamp: the API accepts every signature once.
- Reads and `orders.create` (idempotent on `clientOrderId`) are retried after a connection
  failure, a timeout and HTTP 500, 502, 503 and 504. Every call is retried after
  `429 RATE_LIMITED` and `503 RATE_UNAVAILABLE`, which are refused before anything happens.
- A payment notice, cancel, quote or sandbox action whose answer was lost is **not** sent
  again: read the order to see where it stands.
- Defaults: 2 retries with backoff (`maxRetries`), 30 seconds per attempt (`timeoutMs`).
  Both can be set on the client and per call, with an `AbortSignal` too:

```ts
const twopay = new TwoPay({ apiKey, apiSecret, maxRetries: 3, timeoutMs: 15_000 });
await twopay.orders.get(id, { signal: AbortSignal.timeout(5_000), maxRetries: 0 });
```

## Webhooks

2Pay POSTs a signed `order.updated` event when one of your orders is created, changes
status, or has its deposit address paused or resumed. Verify it with the **raw** body,
before any JSON parsing:

```ts
import express from "express";
import { verifyWebhook, TwoPayWebhookError } from "@2pay/sdk";

const app = express();
app.post("/webhooks/2pay", express.raw({ type: "application/json" }), (req, res) => {
  let event;
  try {
    event = verifyWebhook({ payload: req.body, headers: req.headers, secret: process.env.TWOPAY_WEBHOOK_SECRET! });
  } catch (err) {
    if (err instanceof TwoPayWebhookError) return res.status(400).send(err.reason);
    throw err;
  }
  // Deliveries can repeat and arrive out of order: deduplicate on event.id, and trust
  // the order's status and updatedAt.
  if (event.type === "order.updated") {
    const { status, order, change } = event.data;
    console.log(order.clientOrderId, status, change ?? "");
  }
  res.sendStatus(204);
});
```

`verifyWebhook` checks the `X-2Pay-Signature` HMAC in constant time and that
`X-2Pay-Timestamp` is within 5 minutes (`toleranceMs`). It takes Fetch `Headers`, Node's
`req.headers` or a plain object, and the body as a string, `Buffer` or `Uint8Array`. In a
Fetch-style handler (Next.js route handlers, Hono, Bun): `payload: await request.text(),
headers: request.headers`. `twopay.webhooks.test()` sends a signed `ping` to check your
endpoint.

## Sandbox

```ts
const sandbox = new TwoPay({ apiKey: "tp_test_…", apiSecret: "tps_…" });
const order = await sandbox.orders.create({ quoteId, clientOrderId: "test-1", walletAddress });
await sandbox.orders.submitPayment(order.id, { reference: "any reference" });
await sandbox.sandbox.simulate(order.id, { action: "complete" });              // or wait ~30 s
await sandbox.sandbox.simulate(order.id, { action: "reject", reason: "Name does not match" });
await sandbox.sandbox.simulate(sellId, { action: "complete", usdtReceived: "500" }); // underpaid sell
await sandbox.sandbox.simulate(sellId, { action: "pause_deposit" });               // and resume_deposit
```

The sandbox gives test payment details only: never pay them. `sandbox.simulate` refuses a
live key without sending anything.

## Signing yourself

The signing functions are exported for your own HTTP stack or tests:

```ts
import { signedHeaders, signWebhook } from "@2pay/sdk";
const headers = signedHeaders(apiKey, apiSecret, { timestamp: Date.now(), method: "GET", pathWithQuery: "/v1/rates", body: "" });
```

## Options

| Option | Default | |
|---|---|---|
| `apiKey`, `apiSecret` | required | `tp_live_…`/`tp_test_…` and `tps_…` |
| `environment` | from the key | `"live"` or `"sandbox"` |
| `baseUrl` | the environment's | an origin, e.g. a local mock `http://localhost:8080` |
| `timeoutMs` | `30000` | per attempt |
| `maxRetries` | `2` | `0` turns retries off |
| `fetch` | global `fetch` | e.g. one with a proxy agent |
| `userAgent` | | appended to `2pay-sdk-typescript/<version>` |

## Development

```bash
npm ci
npm run typecheck && npm test && npm run build
# against a real sandbox (or a local stack with TWOPAY_SANDBOX_BASE_URL):
TWOPAY_SANDBOX_API_KEY=tp_test_… TWOPAY_SANDBOX_API_SECRET=tps_… npm run test:sandbox
```

The tests run against an in-process API that checks signatures like 2Pay's gateway does,
check the shared signing vectors in `../testdata` (which the Go backend checks too), and
compare every operation, enum and type with `openapi/openapi.yaml`.

MIT licensed.
