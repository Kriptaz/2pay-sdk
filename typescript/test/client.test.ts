import { createServer } from "node:http";
import type { AddressInfo } from "node:net";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { SDK_VERSION, TwoPay, TwoPayApiError, TwoPayConnectionError, verifyWebhook, type WebhookEvent } from "../src/index.js";
import { MockApi } from "./mockApi.js";

const TRON_WALLET = "TQeQCrrsKMjjGHopKt2rGajrLTMzNJFRYw";
const txHash = (n: number) => n.toString(16).padStart(64, "0");

let api: MockApi;
let client: TwoPay;

beforeEach(async () => {
  api = await new MockApi().start();
  client = new TwoPay({ apiKey: api.apiKey, apiSecret: api.apiSecret, baseUrl: api.url, maxRetries: 2 });
});

afterEach(async () => {
  await api.stop();
});

async function placeBuy(clientOrderId: string) {
  const quote = await client.quotes.create({ side: "buy", amount: "1700.00", network: "TRC20" });
  return client.orders.create({ quoteId: quote.id, clientOrderId, walletAddress: TRON_WALLET });
}

describe("configuration", () => {
  it("takes the environment from the key", () => {
    expect(new TwoPay({ apiKey: "tp_test_x", apiSecret: "s" })).toMatchObject({ environment: "sandbox", baseUrl: "https://api-sandbox.2pay.az" });
    expect(new TwoPay({ apiKey: "tp_live_x", apiSecret: "s" })).toMatchObject({ environment: "live", baseUrl: "https://api.2pay.az" });
    expect(new TwoPay({ apiKey: "partner_x", apiSecret: "s", environment: "sandbox" }).environment).toBe("sandbox");
  });

  it("refuses a key of the other environment, an unknown key without an environment, and missing secrets", () => {
    expect(() => new TwoPay({ apiKey: "tp_test_x", apiSecret: "s", environment: "live" })).toThrow(/sandbox API, not live/);
    expect(() => new TwoPay({ apiKey: "tp_live_x", apiSecret: "s", environment: "sandbox" })).toThrow(TypeError);
    expect(() => new TwoPay({ apiKey: "abc", apiSecret: "s" })).toThrow(/tp_live_ or tp_test_/);
    expect(() => new TwoPay({ apiKey: "tp_test_x", apiSecret: "" })).toThrow(/apiSecret/);
    expect(() => new TwoPay({ apiKey: "", apiSecret: "s" })).toThrow(/apiKey/);
  });

  it("takes the base URL as an origin, with or without /v1", () => {
    const base = (baseUrl: string) => new TwoPay({ apiKey: "tp_test_x", apiSecret: "s", baseUrl }).baseUrl;
    expect(base("https://api-sandbox.2pay.az/v1")).toBe("https://api-sandbox.2pay.az");
    expect(base("https://api-sandbox.2pay.az/v1/")).toBe("https://api-sandbox.2pay.az");
    expect(base("http://localhost:8080/")).toBe("http://localhost:8080");
    expect(() => base("https://example.com/proxy/v1")).toThrow(/origin/);
    expect(() => base("ftp://example.com")).toThrow(/http/);
    expect(() => base("not a url")).toThrow(/not a URL/);
  });

  it("checks retry and timeout options", () => {
    expect(() => new TwoPay({ apiKey: "tp_test_x", apiSecret: "s", maxRetries: -1 })).toThrow(/maxRetries/);
    expect(() => new TwoPay({ apiKey: "tp_test_x", apiSecret: "s", timeoutMs: 0 })).toThrow(/timeoutMs/);
  });
});

describe("signed requests", () => {
  it("signs every call so the API accepts it, with a fresh signature each time", async () => {
    const rates = await client.rates.get();
    expect(rates.buyNetworks).toContain("TRC20");
    await client.account.get();
    await client.orders.list({ status: "completed", limit: 5 });
    const signed = api.requests.filter((r) => r.url !== "/v1/openapi.yaml");
    expect(signed).toHaveLength(3);
    expect(api.handled).toBe(3);
    expect(new Set(signed.map((r) => r.headers["x-signature"])).size).toBe(3);
    for (const r of signed) {
      expect(r.headers["x-api-key"]).toBe(api.apiKey);
      expect(Math.abs(Number(r.headers["x-timestamp"]) - Date.now())).toBeLessThan(5_000);
      expect(r.headers["user-agent"]).toMatch(new RegExp(`^2pay-sdk-typescript/${SDK_VERSION.replace(/\./g, "\\.")} `));
    }
    expect(api.requests[2]!.url).toBe("/v1/orders?status=completed&limit=5");
  });

  it("never signs two requests alike, even identical ones in the same millisecond", async () => {
    const results = await Promise.all(Array.from({ length: 25 }, () => client.rates.get()));
    expect(results).toHaveLength(25);
    expect(api.handled).toBe(25);
    expect(new Set(api.requests.map((r) => r.headers["x-timestamp"])).size).toBe(25);
  });

  it("gives the answer's details in lastResponse, which JSON leaves out", async () => {
    const rates = await client.rates.get();
    expect(rates.lastResponse).toEqual({ status: 200, requestId: "req_1", environment: "sandbox", idempotentReplayed: false });
    expect(JSON.parse(JSON.stringify(rates))).not.toHaveProperty("lastResponse");
    expect(Object.keys(rates)).not.toContain("lastResponse");
  });

  it("fetches the OpenAPI document without signing it", async () => {
    const yaml = await client.openApi();
    expect(yaml).toMatch(/^openapi: 3\.1\.0/);
    const req = api.requests.at(-1)!;
    expect(req.headers["x-signature"]).toBeUndefined();
  });

  it("surfaces the API's refusal of a key of the other environment", async () => {
    const live = await new MockApi({ environment: "live" }).start();
    try {
      const wrong = new TwoPay({ apiKey: "tp_test_abc", apiSecret: "s", baseUrl: live.url });
      const err = await wrong.rates.get().catch((e: unknown) => e);
      expect(err).toBeInstanceOf(TwoPayApiError);
      expect(err).toMatchObject({ status: 401, code: "INVALID_SIGNATURE", environment: "live" });
      expect((err as Error).message).toMatch(/sandbox key/);
    } finally {
      await live.stop();
    }
  });

  it("is refused with a wrong secret", async () => {
    const wrong = new TwoPay({ apiKey: api.apiKey, apiSecret: "tps_wrong", baseUrl: api.url });
    await expect(wrong.rates.get()).rejects.toMatchObject({ status: 401, code: "INVALID_SIGNATURE", requestId: "req_1" });
  });
});

describe("buying", () => {
  it("quotes, orders, reports the payment and completes in the sandbox", async () => {
    const quote = await client.quotes.create({ side: "buy", amount: "1700.00", network: "TRC20" });
    expect(quote.send).toEqual({ amount: "1700.00", currency: "AZN" });
    const order = await client.orders.create({ quoteId: quote.id, clientOrderId: "inv-2026:12.1", walletAddress: TRON_WALLET });
    expect(order.lastResponse.status).toBe(201);
    expect(order.lastResponse.idempotentReplayed).toBe(false);
    expect(order.status).toBe("pending_payment");
    expect(order.paymentInstructions.method).toBe("bank_transfer");

    const paid = await client.orders.submitPayment(order.id, { reference: "FT2610150042" });
    expect(paid.status).toBe("payment_submitted");
    const done = await client.sandbox.simulate("inv-2026:12.1", { action: "complete" });
    expect(done.status).toBe("completed");
    expect(done.payoutTxHash).toMatch(/^f{64}$/);
    const read = await client.orders.get("inv-2026:12.1");
    expect(read.id).toBe(order.id);
    // The clientOrderId travels in the path as it is (":" is allowed there), signed as sent.
    expect(api.requests.some((r) => r.url === "/v1/orders/inv-2026:12.1")).toBe(true);
  });

  it("returns the same order for the same clientOrderId and quote, and refuses it with another quote", async () => {
    const quote = await client.quotes.create({ side: "buy", amount: "500.00", network: "BEP20" });
    const first = await client.orders.create({ quoteId: quote.id, clientOrderId: "inv-7", walletAddress: "0x52908400098527886E0F7030069857D2E4169EE7" });
    const again = await client.orders.create({ quoteId: quote.id, clientOrderId: "inv-7", walletAddress: "0x52908400098527886E0F7030069857D2E4169EE7" });
    expect(again.id).toBe(first.id);
    expect(again.lastResponse).toMatchObject({ status: 200, idempotentReplayed: true });

    const other = await client.quotes.create({ side: "buy", amount: "500.00", network: "BEP20" });
    const err = await client.orders.create({ quoteId: other.id, clientOrderId: "inv-7", walletAddress: TRON_WALLET }).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(TwoPayApiError);
    expect(err).toMatchObject({ status: 409, code: "IDEMPOTENCY_CONFLICT" });
    expect(api.orderCount()).toBe(1);
  });

  it("cancels an unpaid order once", async () => {
    const order = await placeBuy("inv-cancel");
    expect((await client.orders.cancel(order.id)).status).toBe("cancelled");
    await expect(client.orders.cancel(order.id)).rejects.toMatchObject({ status: 409, code: "ORDER_NOT_CANCELLABLE" });
  });
});

describe("selling", () => {
  it("pays an underpaid sale for the USDT that arrived, and pauses the deposit address", async () => {
    const quote = await client.quotes.create({ side: "sell", amount: "1000", network: "TRC20" });
    const order = await client.orders.create({ quoteId: quote.id, clientOrderId: "sell-1" });
    expect(order.paymentInstructions).toMatchObject({ method: "crypto_deposit", network: "TRC20" });
    const paused = await client.sandbox.simulate(order.id, { action: "pause_deposit" });
    expect(paused.paymentInstructions.paused).toBe(true);
    const resumed = await client.sandbox.simulate(order.id, { action: "resume_deposit" });
    expect(resumed.paymentInstructions.paused).toBeUndefined();
    await client.orders.submitPayment(order.id, { txHash: txHash(1) });
    const done = await client.sandbox.simulate(order.id, { action: "complete", usdtReceived: "500" });
    expect(done.payout).toMatchObject({ adjusted: true, usdt: { amount: "500.000000", currency: "USDT" } });
    // The request body went out as JSON with only the fields given.
    expect(JSON.parse(api.requests.at(-1)!.body)).toEqual({ action: "complete", usdtReceived: "500" });
  });

  it("rejects and expires in the sandbox", async () => {
    const a = await placeBuy("rej-1");
    await client.orders.submitPayment(a.id, { reference: "FT-1" });
    const rejected = await client.sandbox.simulate(a.id, { action: "reject", reason: "Ödəyicinin adı uyğun gəlmir" });
    expect(rejected).toMatchObject({ status: "rejected", rejectionReason: "Ödəyicinin adı uyğun gəlmir" });
    const b = await placeBuy("exp-1");
    expect((await client.sandbox.simulate(b.id, { action: "expire" })).status).toBe("expired");
  });

  it("does not send simulate with a live key", async () => {
    const live = new TwoPay({ apiKey: "tp_live_x", apiSecret: "s", baseUrl: api.url });
    await expect(live.sandbox.simulate("x", { action: "complete" })).rejects.toThrow(/sandbox/);
    expect(api.requests).toHaveLength(0);
  });
});

describe("listing", () => {
  it("pages with the cursor as given (percent-encoded and signed as sent)", async () => {
    for (let i = 0; i < 5; i++) await placeBuy(`page-${i}`);
    const first = await client.orders.list({ limit: 2 });
    expect(first.data.map((o) => o.clientOrderId)).toEqual(["page-4", "page-3"]);
    expect(first.nextCursor).toMatch(/=$/);
    const second = await client.orders.list({ limit: 2, cursor: first.nextCursor! });
    expect(second.data.map((o) => o.clientOrderId)).toEqual(["page-2", "page-1"]);
    expect(api.requests.at(-1)!.url).toBe(`/v1/orders?limit=2&cursor=${encodeURIComponent(first.nextCursor!)}`);

    const all: string[] = [];
    for await (const order of client.orders.listAll({ limit: 2 })) all.push(order.clientOrderId);
    expect(all).toEqual(["page-4", "page-3", "page-2", "page-1", "page-0"]);

    await client.orders.cancel("page-0");
    const cancelled: string[] = [];
    for await (const order of client.orders.listAll({ status: "cancelled" })) cancelled.push(order.clientOrderId);
    expect(cancelled).toEqual(["page-0"]);
  });

  it("refuses an order id that can't travel in the path", async () => {
    for (const id of ["", ".", "..", "a/b", "x?y", "ö", "a".repeat(65)]) {
      await expect(client.orders.get(id)).rejects.toThrow(TypeError);
    }
    expect(api.requests).toHaveLength(0);
  });
});

describe("errors and retries", () => {
  it("throws the API's code and message", async () => {
    const err = await client.quotes.create({ side: "buy", amount: "17.001", network: "TRC20" }).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(TwoPayApiError);
    expect(err).toMatchObject({ status: 400, code: "VALIDATION_ERROR", message: "amount: malformed", environment: "sandbox" });
    expect((err as TwoPayApiError).requestId).toMatch(/^req_/);
  });

  it("retries a read after a server error, signing it again", async () => {
    api.faults.push({ match: "GET /v1/rates", status: 503, code: "SERVICE_UNAVAILABLE", times: 1 });
    const rates = await client.rates.get();
    expect(rates.ordersPaused).toBe(false);
    expect(api.requests).toHaveLength(2);
    expect(api.requests[0]!.headers["x-signature"]).not.toBe(api.requests[1]!.headers["x-signature"]);
  });

  it("does not retry a quote after a server error, but does after 429 and RATE_UNAVAILABLE", async () => {
    api.faults.push({ match: "POST /v1/quotes", status: 500, code: "INTERNAL_ERROR", times: 1 });
    await expect(client.quotes.create({ side: "buy", amount: "100.00", network: "TRC20" })).rejects.toMatchObject({ status: 500, code: "INTERNAL_ERROR" });
    expect(api.requests).toHaveLength(1);

    api.faults.push({ match: "POST /v1/quotes", status: 429, code: "RATE_LIMITED", headers: { "Retry-After": "0" }, times: 1 });
    api.faults.push({ match: "POST /v1/quotes", status: 503, code: "RATE_UNAVAILABLE", times: 1 });
    const quote = await client.quotes.create({ side: "buy", amount: "100.00", network: "TRC20" });
    expect(quote.id).toBeTruthy();
    expect(api.requests).toHaveLength(4);
  });

  it("stops after maxRetries", async () => {
    api.faults.push({ match: "GET /v1/account", status: 503, code: "SERVICE_UNAVAILABLE", times: 10 });
    await expect(client.account.get({ maxRetries: 1 })).rejects.toMatchObject({ status: 503, code: "SERVICE_UNAVAILABLE" });
    expect(api.requests).toHaveLength(2);
  });

  it("retries an order whose answer was lost and gets the one order back", async () => {
    const quote = await client.quotes.create({ side: "buy", amount: "300.00", network: "TRC20" });
    api.faults.push({ match: "POST /v1/orders", drop: "after", times: 1 });
    const order = await client.orders.create({ quoteId: quote.id, clientOrderId: "lost-1", walletAddress: TRON_WALLET });
    expect(order.lastResponse.idempotentReplayed).toBe(true);
    expect(api.orderCount()).toBe(1);
  });

  it("does not resend a payment notice whose answer was lost", async () => {
    const order = await placeBuy("pay-lost");
    api.faults.push({ match: "POST /v1/orders/", drop: "after", times: 1 });
    const err = await client.orders.submitPayment(order.id, { reference: "FT-9" }).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(TwoPayConnectionError);
    expect((err as TwoPayConnectionError).timedOut).toBe(false);
    expect((await client.orders.get(order.id)).status).toBe("payment_submitted");
  });

  it("times out", async () => {
    api.faults.push({ match: "GET /v1/rates", delayMs: 400, times: 1 });
    const err = await client.rates.get({ timeoutMs: 100, maxRetries: 0 }).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(TwoPayConnectionError);
    expect((err as TwoPayConnectionError).timedOut).toBe(true);
  });

  it("can be cancelled with an AbortSignal", async () => {
    api.faults.push({ match: "GET /v1/rates", delayMs: 400, times: 1 });
    const controller = new AbortController();
    setTimeout(() => controller.abort(new Error("stop")), 50);
    await expect(client.rates.get({ signal: controller.signal })).rejects.toThrow("stop");
  });

  it("keeps the status of an answer that is not the API's JSON", async () => {
    api.faults.push({ match: "GET /v1/account", status: 502, rawBody: "<html>Bad gateway</html>", times: 3 });
    await expect(client.account.get()).rejects.toMatchObject({ status: 502, code: "HTTP_502", message: "<html>Bad gateway</html>" });
  });
});

describe("webhooks", () => {
  it("receives the signed ping that webhooks.test sends and verifies it", async () => {
    const received: WebhookEvent[] = [];
    const secret = api.webhookSecret;
    const server = createServer((req, res) => {
      const chunks: Buffer[] = [];
      req.on("data", (c: Buffer) => chunks.push(c));
      req.on("end", () => {
        try {
          received.push(verifyWebhook({ payload: Buffer.concat(chunks), headers: req.headers, secret }));
          res.writeHead(204).end();
        } catch {
          res.writeHead(400).end();
        }
      });
    });
    await new Promise<void>((r) => server.listen(0, "127.0.0.1", r));
    try {
      const noUrl = await client.webhooks.test();
      expect(noUrl).toMatchObject({ delivered: false, status: null });
      api.webhookUrl = `http://127.0.0.1:${(server.address() as AddressInfo).port}/hooks/2pay`;
      const result = await client.webhooks.test();
      expect(result).toMatchObject({ delivered: true, status: 204, error: null });
      expect(received).toHaveLength(1);
      expect(received[0]).toMatchObject({ type: "ping", data: {} });
      api.webhookSecret = "whsec_rotated";
      expect(await client.webhooks.test()).toMatchObject({ delivered: false, status: 400 });
    } finally {
      await new Promise<void>((r) => server.close(() => r()));
    }
  });
});
