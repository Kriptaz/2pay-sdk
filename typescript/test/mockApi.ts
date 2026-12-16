/**
 * An in-process stand-in for the 2Pay B2B API that checks every signature the way the gateway
 * and the partners service do (the 2Pay API's gateway and partners service):
 * the three headers, the key's environment, a timestamp within 5 minutes, HMAC-SHA256 over
 * "<timestamp>\n<METHOD>\n<path?query as sent>\n<sha256(body)>", and each signature once.
 * Behind it, a small model of quotes, orders, idempotency, payment notices, cancels, paging
 * and the sandbox simulator, with the API's status codes and error codes.
 */
import { createHash, createHmac, randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import { createServer, type IncomingMessage, type Server, type ServerResponse } from "node:http";
import type { AddressInfo } from "node:net";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

export const OPENAPI_PATH = join(dirname(fileURLToPath(import.meta.url)), "..", "..", "openapi", "openapi.yaml");

export interface RecordedRequest {
  method: string;
  url: string;
  headers: Record<string, string | string[] | undefined>;
  body: string;
}

export interface Fault {
  /** Only for requests whose `METHOD /path` (without query) starts with this. */
  match?: string;
  /** Answer with this status and error code instead of handling the request. */
  status?: number;
  code?: string;
  /** A body that is not the API's JSON. */
  rawBody?: string;
  headers?: Record<string, string>;
  /** Close the connection without an answer, after handling the request (true) or before it. */
  drop?: "before" | "after";
  /** Wait this long before answering. */
  delayMs?: number;
  times: number;
}

interface StoredQuote {
  id: string;
  side: "buy" | "sell";
  network: string;
  amount: string;
  expiresAt: number;
  used: boolean;
}

type Json = Record<string, unknown>;

class HttpError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string
  ) {
    super(message);
  }
}

const NETWORKS = ["TRC20", "BEP20", "SOL", "ARBITRUM", "AVAXC", "TON", "ERC20", "MANTLE"];
const WINDOW_MS = 5 * 60 * 1000;

export class MockApi {
  readonly requests: RecordedRequest[] = [];
  readonly faults: Fault[] = [];
  /** Signed requests that reached the handlers (after the signature check). */
  handled = 0;
  url = "";
  webhookUrl: string | null = null;
  webhookSecret = "whsec_mock";
  readonly environment: "live" | "sandbox";
  readonly apiKey: string;
  readonly apiSecret: string;

  #server: Server;
  #nonces = new Set<string>();
  #quotes = new Map<string, StoredQuote>();
  #orders: Json[] = [];
  #byClientId = new Map<string, { quoteId: string; orderId: string }>();
  #seq = 0;

  constructor(opts: { environment?: "live" | "sandbox"; apiKey?: string; apiSecret?: string } = {}) {
    this.environment = opts.environment ?? "sandbox";
    this.apiKey = opts.apiKey ?? (this.environment === "sandbox" ? "tp_test_mock0001" : "tp_live_mock0001");
    this.apiSecret = opts.apiSecret ?? "tps_mocksecret";
    this.#server = createServer((req, res) => void this.#handle(req, res));
  }

  async start(): Promise<this> {
    await new Promise<void>((resolve) => this.#server.listen(0, "127.0.0.1", resolve));
    this.url = `http://127.0.0.1:${(this.#server.address() as AddressInfo).port}`;
    return this;
  }

  async stop(): Promise<void> {
    this.#server.closeAllConnections();
    await new Promise<void>((resolve) => this.#server.close(() => resolve()));
  }

  orderCount(): number {
    return this.#orders.length;
  }

  async #handle(req: IncomingMessage, res: ServerResponse): Promise<void> {
    const chunks: Buffer[] = [];
    for await (const chunk of req) chunks.push(chunk as Buffer);
    const raw = Buffer.concat(chunks);
    const url = req.url ?? "/";
    this.requests.push({ method: req.method ?? "", url, headers: req.headers, body: raw.toString("utf8") });

    const pathOnly = url.split("?")[0] ?? "";
    const fault = this.faults.find((f) => f.times > 0 && (!f.match || `${req.method} ${pathOnly}`.startsWith(f.match)));
    if (fault) fault.times--;
    if (fault?.delayMs) await new Promise((r) => setTimeout(r, fault.delayMs));
    if (res.destroyed) return;
    if (fault?.drop === "before") {
      req.socket.destroy();
      return;
    }

    res.setHeader("X-Request-Id", `req_${++this.#seq}`);
    res.setHeader("X-2Pay-Environment", this.environment);
    if (fault && !fault.drop) {
      for (const [k, v] of Object.entries(fault.headers ?? {})) res.setHeader(k, v);
      if (fault.rawBody !== undefined) {
        res.writeHead(fault.status ?? 502, { "Content-Type": "text/html" }).end(fault.rawBody);
      } else {
        this.#send(res, fault.status ?? 500, { error: { code: fault.code ?? "INTERNAL_ERROR", message: "Injected failure" } });
      }
      return;
    }

    try {
      if (req.method === "GET" && pathOnly === "/v1/openapi.yaml") {
        res.writeHead(200, { "Content-Type": "application/yaml; charset=utf-8" }).end(readFileSync(OPENAPI_PATH));
        return;
      }
      res.setHeader("Cache-Control", "no-store");
      this.#verify(req, url, raw);
      this.handled++;
      const { status, body, headers } = await this.#route(req.method ?? "", url, raw.toString("utf8"));
      if (fault?.drop === "after") {
        req.socket.destroy();
        return;
      }
      for (const [k, v] of Object.entries(headers ?? {})) res.setHeader(k, v);
      this.#send(res, status, body);
    } catch (err) {
      if (err instanceof HttpError) this.#send(res, err.status, { error: { code: err.code, message: err.message } });
      else this.#send(res, 500, { error: { code: "INTERNAL_ERROR", message: String(err) } });
    }
  }

  #send(res: ServerResponse, status: number, body: unknown) {
    res.writeHead(status, { "Content-Type": "application/json" }).end(JSON.stringify(body));
  }

  #verify(req: IncomingMessage, url: string, body: Buffer) {
    const key = req.headers["x-api-key"];
    const ts = req.headers["x-timestamp"];
    const sig = req.headers["x-signature"];
    if (typeof key !== "string" || typeof ts !== "string" || typeof sig !== "string" || !key || !ts || !sig) {
      throw new HttpError(401, "UNAUTHENTICATED", "Sign the request with the X-Api-Key, X-Timestamp and X-Signature headers");
    }
    if (!/^-?\d+$/.test(ts)) throw new HttpError(401, "INVALID_SIGNATURE", "X-Timestamp must be unix time in milliseconds");
    if (this.environment === "live" && key.startsWith("tp_test_")) {
      throw new HttpError(401, "INVALID_SIGNATURE", "This is a sandbox key: send it to https://api-sandbox.2pay.az");
    }
    if (this.environment === "sandbox" && key.startsWith("tp_live_")) {
      throw new HttpError(401, "INVALID_SIGNATURE", "This is a live key: send it to https://api.2pay.az");
    }
    if (key !== this.apiKey || sig.length !== 64) throw new HttpError(401, "INVALID_SIGNATURE", "Invalid API key or signature");
    if (Math.abs(Date.now() - Number(ts)) > WINDOW_MS) {
      throw new HttpError(401, "INVALID_SIGNATURE", "Request timestamp is outside the allowed 5 minute window");
    }
    const bodyHash = createHash("sha256").update(body).digest("hex");
    const canonical = `${ts}\n${(req.method ?? "").toUpperCase()}\n${url}\n${bodyHash}`;
    const expected = createHmac("sha256", this.apiSecret).update(canonical).digest("hex");
    if (expected !== sig.toLowerCase()) throw new HttpError(401, "INVALID_SIGNATURE", "Invalid API key or signature");
    if (this.#nonces.has(sig.toLowerCase())) {
      throw new HttpError(401, "INVALID_SIGNATURE", "This request was already used; sign every request, including retries, with a fresh timestamp");
    }
    this.#nonces.add(sig.toLowerCase());
  }

  async #route(method: string, url: string, raw: string): Promise<{ status: number; body: unknown; headers?: Record<string, string> }> {
    const parsed = new URL(url, "http://mock");
    const path = parsed.pathname;
    const json = (): Json => {
      if (!raw) return {};
      try {
        return JSON.parse(raw) as Json;
      } catch {
        throw new HttpError(400, "VALIDATION_ERROR", "body: malformed JSON");
      }
    };
    let m: RegExpExecArray | null;
    if (method === "GET" && path === "/v1/rates") return { status: 200, body: rates() };
    if (method === "POST" && path === "/v1/quotes") return { status: 201, body: this.#quote(json()) };
    if (method === "POST" && path === "/v1/orders") return this.#createOrder(json());
    if (method === "GET" && path === "/v1/orders") return { status: 200, body: this.#list(parsed.searchParams) };
    if (method === "GET" && path === "/v1/account") return { status: 200, body: this.#account() };
    if (method === "POST" && path === "/v1/webhooks/test") return { status: 200, body: await this.#ping() };
    if ((m = /^\/v1\/orders\/([^/]+)$/.exec(path)) && method === "GET") return { status: 200, body: this.#find(m[1]!) };
    if ((m = /^\/v1\/orders\/([^/]+)\/payment$/.exec(path)) && method === "POST") return { status: 200, body: this.#payment(m[1]!, json()) };
    if ((m = /^\/v1\/orders\/([^/]+)\/cancel$/.exec(path)) && method === "POST") return { status: 200, body: this.#cancel(m[1]!) };
    if ((m = /^\/v1\/sandbox\/orders\/([^/]+)\/simulate$/.exec(path)) && method === "POST" && this.environment === "sandbox") {
      return { status: 200, body: this.#simulate(m[1]!, json()) };
    }
    throw new HttpError(404, "NOT_FOUND", "Not found");
  }

  #quote(input: Json) {
    const { side, amount, network } = input;
    if (side !== "buy" && side !== "sell") throw new HttpError(400, "VALIDATION_ERROR", "side: buy or sell");
    const pattern = side === "buy" ? /^\d{1,12}(\.\d{1,2})?$/ : /^\d{1,12}(\.\d{1,6})?$/;
    if (typeof amount !== "string" || !pattern.test(amount)) throw new HttpError(400, "VALIDATION_ERROR", "amount: malformed");
    if (typeof network !== "string" || !NETWORKS.includes(network)) throw new HttpError(422, "UNSUPPORTED_NETWORK", "Unsupported network");
    const q: StoredQuote = { id: randomUUID(), side, network, amount, expiresAt: Date.now() + 5 * 60 * 1000, used: false };
    this.#quotes.set(q.id, q);
    return quoteBody(q);
  }

  #createOrder(input: Json) {
    const { quoteId, clientOrderId, walletAddress } = input;
    if (typeof quoteId !== "string" || !/^[0-9a-f-]{36}$/.test(quoteId)) throw new HttpError(400, "VALIDATION_ERROR", "quoteId: a UUID");
    if (typeof clientOrderId !== "string" || !/^[A-Za-z0-9._:-]{1,64}$/.test(clientOrderId)) {
      throw new HttpError(400, "VALIDATION_ERROR", "clientOrderId: 1-64 of A-Z a-z 0-9 . _ : -");
    }
    const previous = this.#byClientId.get(clientOrderId);
    if (previous) {
      if (previous.quoteId !== quoteId) throw new HttpError(409, "IDEMPOTENCY_CONFLICT", "clientOrderId was used with another quote");
      return { status: 200, body: this.#find(previous.orderId), headers: { "Idempotent-Replayed": "true" } };
    }
    const q = this.#quotes.get(quoteId);
    if (!q) throw new HttpError(404, "QUOTE_NOT_FOUND", "Quote not found");
    if (q.used) throw new HttpError(409, "QUOTE_ALREADY_USED", "The quote already has an order");
    if (q.expiresAt < Date.now()) throw new HttpError(409, "QUOTE_EXPIRED", "The quote has expired. Request a new one.");
    if (q.side === "buy" && typeof walletAddress !== "string") throw new HttpError(400, "VALIDATION_ERROR", "walletAddress: required for a buy");
    if (q.side === "sell" && walletAddress !== undefined) throw new HttpError(400, "VALIDATION_ERROR", "walletAddress: not allowed for a sell");
    q.used = true;
    const now = new Date().toISOString();
    const quote = quoteBody(q);
    const order: Json = {
      id: randomUUID(),
      reference: `2P-${String(this.#orders.length + 1).padStart(8, "0")}`,
      clientOrderId,
      side: q.side,
      status: "pending_payment",
      network: q.network,
      walletAddress: q.side === "buy" ? walletAddress : null,
      send: quote.send,
      receive: quote.receive,
      rate: quote.rate,
      fees: quote.fees,
      paymentInstructions:
        q.side === "buy"
          ? { method: "bank_transfer", amount: quote.send, bankAccount: "AZ00 SBOX 0000 0000 0000 0000 0000", reference: "2P-REF" }
          : { method: "crypto_deposit", amount: quote.send, network: q.network, address: "TSandboxDepositAddressxxxxxxxxxxxx" },
      paymentReference: null,
      depositTxHash: null,
      payoutTxHash: null,
      payout: null,
      rejectionReason: null,
      paymentDeadline: new Date(Date.now() + 2 * 3600 * 1000).toISOString(),
      createdAt: now,
      updatedAt: now,
    };
    this.#orders.unshift(order);
    this.#byClientId.set(clientOrderId, { quoteId, orderId: order.id as string });
    return { status: 201, body: order };
  }

  #find(id: string): Json {
    const order = this.#orders.find((o) => o.id === id || o.clientOrderId === id);
    if (!order) throw new HttpError(404, "ORDER_NOT_FOUND", "Order not found");
    return order;
  }

  #list(params: URLSearchParams) {
    const status = params.get("status");
    const limit = Number(params.get("limit") ?? "50");
    if (!Number.isInteger(limit) || limit < 1 || limit > 100) throw new HttpError(400, "VALIDATION_ERROR", "limit: 1-100");
    const cursor = params.get("cursor");
    let offset = 0;
    if (cursor) {
      // Base64 with padding, so it must travel percent-encoded and be signed as sent.
      const decoded = /^offset:(\d+)$/.exec(Buffer.from(cursor, "base64").toString("utf8"));
      if (!decoded) throw new HttpError(400, "VALIDATION_ERROR", "cursor: invalid");
      offset = Number(decoded[1]);
    }
    const all = this.#orders.filter((o) => !status || o.status === status);
    const data = all.slice(offset, offset + limit);
    const next = offset + limit < all.length ? Buffer.from(`offset:${offset + limit}`).toString("base64") : null;
    return { data, nextCursor: next };
  }

  #payment(id: string, input: Json) {
    const order = this.#find(id);
    if (order.status !== "pending_payment") throw new HttpError(409, "ORDER_NOT_AWAITING_PAYMENT", "Payment was already reported, or the order is closed");
    if (order.side === "buy") {
      if (typeof input.reference !== "string" || input.reference.trim().length < 3) throw new HttpError(400, "VALIDATION_ERROR", "reference: required");
      order.paymentReference = input.reference.trim();
    } else {
      if (typeof input.txHash !== "string" || !/^[0-9a-f]{64}$/.test(input.txHash)) throw new HttpError(400, "VALIDATION_ERROR", "txHash: malformed");
      if (this.#orders.some((o) => o.depositTxHash === input.txHash)) throw new HttpError(409, "TX_ALREADY_USED", "The transaction hash was already reported");
      order.depositTxHash = input.txHash;
    }
    order.status = "payment_submitted";
    order.updatedAt = new Date().toISOString();
    return order;
  }

  #cancel(id: string) {
    const order = this.#find(id);
    if (order.status !== "pending_payment") throw new HttpError(409, "ORDER_NOT_CANCELLABLE", "Only pending_payment orders can be cancelled");
    order.status = "cancelled";
    order.updatedAt = new Date().toISOString();
    return order;
  }

  #simulate(id: string, input: Json) {
    const order = this.#find(id);
    const action = input.action;
    if (!["complete", "reject", "expire", "pause_deposit", "resume_deposit"].includes(action as string)) {
      throw new HttpError(400, "VALIDATION_ERROR", "action: unknown");
    }
    if (action === "complete" || action === "reject") {
      if (order.status !== "payment_submitted") throw new HttpError(409, "ORDER_NOT_REVIEWABLE", "The order is not payment_submitted");
      if (action === "reject") {
        order.status = "rejected";
        order.rejectionReason = (input.reason as string | undefined) ?? "Rejected by the 2Pay sandbox simulator";
      } else {
        order.status = "completed";
        if (order.side === "buy") order.payoutTxHash = "f".repeat(64);
        else {
          const received = (input.usdtReceived as string | undefined) ?? (order.send as Json).amount;
          const adjusted = Number(received) < Number((order.send as Json).amount);
          order.payout = {
            amount: adjusted ? { amount: (Number(received) * 1.6).toFixed(2), currency: "AZN" } : order.receive,
            usdt: { amount: Number(received).toFixed(6), currency: "USDT" },
            adjusted,
          };
        }
      }
    } else if (action === "expire") {
      if (order.status !== "pending_payment") throw new HttpError(409, "ORDER_NOT_AWAITING_PAYMENT", "The order is not pending_payment");
      order.status = "expired";
    } else {
      if (order.side !== "sell") throw new HttpError(400, "VALIDATION_ERROR", "action: pause_deposit and resume_deposit take a sell order");
      const instructions = order.paymentInstructions as Json;
      if (action === "pause_deposit") instructions.paused = true;
      else delete instructions.paused;
    }
    order.updatedAt = new Date().toISOString();
    return order;
  }

  #account() {
    return {
      id: "6f1d1c3e-1b8e-4a49-9d4c-2f1e0b9a7c55",
      name: "Mock Bank",
      status: "active",
      payoutAccount: "AZ21NABZ00000000137010001944",
      maxOrderAzn: "100000.00",
      dailyLimitAzn: "500000.00",
      webhookUrl: this.webhookUrl,
      createdAt: "2026-12-01T10:00:00.000Z",
      kind: "bank",
      taxId: "1234567891",
      contactEmail: "api@example.com",
      keys: [{ id: this.apiKey, label: "server", allowedIps: [], createdAt: "2026-12-01T10:00:00.000Z", lastUsedAt: null, revokedAt: null }],
    };
  }

  async #ping() {
    if (!this.webhookUrl) return { delivered: false, status: null, error: "No webhook URL is configured for this account" };
    const body = JSON.stringify({ id: `evt_test_${randomUUID().slice(0, 8)}`, type: "ping", createdAt: new Date().toISOString(), data: {} });
    const ts = Date.now();
    const signature = createHmac("sha256", this.webhookSecret).update(`${ts}.${body}`).digest("hex");
    try {
      const res = await fetch(this.webhookUrl, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "User-Agent": "2Pay-Webhooks/1",
          "X-2Pay-Event-Id": JSON.parse(body).id,
          "X-2Pay-Timestamp": String(ts),
          "X-2Pay-Signature": signature,
        },
        body,
      });
      return { delivered: res.ok, status: res.status, error: res.ok ? null : `endpoint answered ${res.status}` };
    } catch (err) {
      return { delivered: false, status: null, error: String(err) };
    }
  }
}

function rates() {
  const fees = Object.fromEntries(NETWORKS.map((n) => [n, n === "ERC20" ? "5" : "1"]));
  return {
    buy: { rate: "1.7050", platformRate: "0.015", networkFees: fees, minUsdt: "15" },
    sell: { rate: "1.6950", platformRate: "0.015", networkFees: fees, minUsdt: "15" },
    buyNetworks: NETWORKS,
    sellNetworks: NETWORKS.filter((n) => n !== "MANTLE"),
    ordersPaused: false,
    fetchedAt: new Date().toISOString(),
  };
}

function quoteBody(q: StoredQuote) {
  const rate = q.side === "buy" ? 1.705 : 1.695;
  const send = q.side === "buy" ? { amount: Number(q.amount).toFixed(2), currency: "AZN" } : { amount: Number(q.amount).toFixed(6), currency: "USDT" };
  const receive =
    q.side === "buy"
      ? { amount: ((Number(q.amount) / rate) * 0.985 - 1).toFixed(6), currency: "USDT" }
      : { amount: ((Number(q.amount) - 1) * rate * 0.985).toFixed(2), currency: "AZN" };
  return {
    id: q.id,
    side: q.side,
    network: q.network,
    send,
    receive,
    rate: rate.toFixed(4),
    fees: { network: { amount: "1.000000", currency: "USDT" }, platformRate: "0.015" },
    expiresAt: new Date(q.expiresAt).toISOString(),
  };
}
