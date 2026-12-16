import { TwoPayApiError, TwoPayConnectionError, TwoPayError } from "./errors.js";
import { signedHeaders } from "./signing.js";
import type {
  Account,
  ListOrdersParams,
  Order,
  OrderInput,
  OrderPage,
  PaymentInput,
  Quote,
  QuoteInput,
  Rates,
  SimulateInput,
  WebhookTestResult,
} from "./types.js";
import { SDK_VERSION } from "./version.js";

export type Environment = "live" | "sandbox";

/** Where each environment's API lives. */
export const BASE_URLS: Readonly<Record<Environment, string>> = {
  live: "https://api.2pay.az",
  sandbox: "https://api-sandbox.2pay.az",
};

const KEY_PREFIXES: Readonly<Record<Environment, string>> = { live: "tp_live_", sandbox: "tp_test_" };

/**
 * Every operation of the API by its OpenAPI `operationId`. `retrySafe` operations may be sent
 * again after a failure that leaves their outcome unknown: reads, and `createOrder`, which is
 * idempotent on `clientOrderId`.
 */
export const OPERATIONS = {
  getRates: { method: "GET", path: "/v1/rates", retrySafe: true },
  createQuote: { method: "POST", path: "/v1/quotes", retrySafe: false },
  createOrder: { method: "POST", path: "/v1/orders", retrySafe: true },
  listOrders: { method: "GET", path: "/v1/orders", retrySafe: true },
  getOrder: { method: "GET", path: "/v1/orders/{id}", retrySafe: true },
  submitPayment: { method: "POST", path: "/v1/orders/{id}/payment", retrySafe: false },
  cancelOrder: { method: "POST", path: "/v1/orders/{id}/cancel", retrySafe: false },
  getAccount: { method: "GET", path: "/v1/account", retrySafe: true },
  testWebhook: { method: "POST", path: "/v1/webhooks/test", retrySafe: false },
  simulateOrder: { method: "POST", path: "/v1/sandbox/orders/{id}/simulate", retrySafe: false },
  getOpenApi: { method: "GET", path: "/v1/openapi.yaml", retrySafe: true },
} as const satisfies Record<string, { method: "GET" | "POST"; path: string; retrySafe: boolean }>;

export type OperationId = keyof typeof OPERATIONS;

export interface TwoPayOptions {
  /** Key id: `tp_live_…` (live) or `tp_test_…` (sandbox). */
  apiKey: string;
  /** The key's secret (`tps_…`). Keep it on your servers, never in a browser or app. */
  apiSecret: string;
  /** Defaults to the key's environment. */
  environment?: Environment;
  /** Another address for the API, e.g. a local mock: an origin such as `http://localhost:8080`, optionally with `/v1`. */
  baseUrl?: string;
  /** Per attempt, in milliseconds (default 30 000). */
  timeoutMs?: number;
  /** Extra attempts after a failure that is safe to retry (default 2; 0 turns retries off). */
  maxRetries?: number;
  /** A `fetch` to use instead of the global one. */
  fetch?: typeof fetch;
  /** Appended to the SDK's User-Agent, e.g. `acme-treasury/3.1`. */
  userAgent?: string;
}

/** Per call. */
export interface RequestOptions {
  /** Cancels the call (and its retries). */
  signal?: AbortSignal;
  timeoutMs?: number;
  maxRetries?: number;
}

/** What the API's answer said besides its body. */
export interface ResponseInfo {
  status: number;
  /** `X-Request-Id`: quote it when you contact 2Pay. */
  requestId: string | null;
  /** `X-2Pay-Environment`: `live` or `sandbox`. */
  environment: string | null;
  /** `true` when `createOrder` returned an order placed before with the same `clientOrderId` (`Idempotent-Replayed`). */
  idempotentReplayed: boolean;
}

/** A result with the answer's details in `lastResponse` (not enumerable, so not in JSON). */
export type WithResponse<T> = T & { readonly lastResponse: ResponseInfo };

const ORDER_ID = /^[A-Za-z0-9._:-]{1,64}$/;
const DEFAULT_TIMEOUT_MS = 30_000;
const DEFAULT_MAX_RETRIES = 2;
const MAX_RETRY_AFTER_MS = 30_000;

/**
 * Client of the 2Pay B2B API v1. It signs every request (HMAC-SHA256 over the timestamp,
 * method, path with query and body hash; a fresh timestamp on every attempt, as each
 * signature is accepted once), retries what is safe to retry, and throws `TwoPayApiError`
 * with the API's stable `code`.
 *
 * ```ts
 * const twopay = new TwoPay({ apiKey: process.env.TWOPAY_API_KEY!, apiSecret: process.env.TWOPAY_API_SECRET! });
 * const quote = await twopay.quotes.create({ side: "buy", amount: "1700.00", network: "TRC20" });
 * const order = await twopay.orders.create({ quoteId: quote.id, clientOrderId: "inv-42", walletAddress: "T…" });
 * ```
 */
export class TwoPay {
  /** `live` or `sandbox`. */
  readonly environment: Environment;
  /** The origin requests go to, e.g. `https://api.2pay.az`. */
  readonly baseUrl: string;

  readonly rates: {
    /** Current rates and fees, the networks open for buying and selling, and `ordersPaused`. */
    get(options?: RequestOptions): Promise<WithResponse<Rates>>;
  };

  readonly quotes: {
    /** Locks a price for 5 minutes; a quote is good for one order. */
    create(input: QuoteInput, options?: RequestOptions): Promise<WithResponse<Quote>>;
  };

  readonly orders: {
    /**
     * Places an order from a quote. Idempotent on `clientOrderId`: repeating it with the same
     * quote returns the order placed before (`lastResponse.idempotentReplayed`), so it is safe
     * to retry, and the SDK does.
     */
    create(input: OrderInput, options?: RequestOptions): Promise<WithResponse<Order>>;
    /** One of your orders, by 2Pay id or by your `clientOrderId`. */
    get(id: string, options?: RequestOptions): Promise<WithResponse<Order>>;
    /** One page of your orders, newest first. */
    list(params?: ListOrdersParams, options?: RequestOptions): Promise<WithResponse<OrderPage>>;
    /** Every order (filtered by `status`), newest first, fetching the pages as you go. */
    listAll(params?: Omit<ListOrdersParams, "cursor">, options?: RequestOptions): AsyncGenerator<Order, void, undefined>;
    /** Reports your payment: `{ reference }` (bank transfer, buy) or `{ txHash }` (sell). */
    submitPayment(id: string, input: PaymentInput, options?: RequestOptions): Promise<WithResponse<Order>>;
    /** Cancels an order that is still `pending_payment`. */
    cancel(id: string, options?: RequestOptions): Promise<WithResponse<Order>>;
  };

  readonly account: {
    /** Your company, limits, payout account, webhook URL and API keys. */
    get(options?: RequestOptions): Promise<WithResponse<Account>>;
  };

  readonly webhooks: {
    /** Sends a signed `ping` event to your webhook URL now and reports the result. */
    test(options?: RequestOptions): Promise<WithResponse<WebhookTestResult>>;
  };

  readonly sandbox: {
    /**
     * Sandbox only: completes, rejects or expires a test order now, or pauses and resumes
     * 2Pay's deposit address on a sell order's network for your company.
     */
    simulate(id: string, input: SimulateInput, options?: RequestOptions): Promise<WithResponse<Order>>;
  };

  readonly #apiKey: string;
  readonly #apiSecret: string;
  readonly #fetch: typeof fetch;
  readonly #timeoutMs: number;
  readonly #maxRetries: number;
  readonly #userAgent: string;
  /** The last X-Timestamp this client signed with (see #timestamp). */
  #lastTimestamp = 0;

  constructor(options: TwoPayOptions) {
    if (!options || typeof options.apiKey !== "string" || !options.apiKey.trim()) throw new TypeError("TwoPay: apiKey is required");
    if (typeof options.apiSecret !== "string" || !options.apiSecret.trim()) throw new TypeError("TwoPay: apiSecret is required");
    this.#apiKey = options.apiKey.trim();
    this.#apiSecret = options.apiSecret.trim();

    const fromKey = (Object.keys(KEY_PREFIXES) as Environment[]).find((env) => this.#apiKey.startsWith(KEY_PREFIXES[env]));
    if (options.environment !== undefined && options.environment !== "live" && options.environment !== "sandbox") {
      throw new TypeError(`TwoPay: environment must be "live" or "sandbox"`);
    }
    if (fromKey && options.environment && options.environment !== fromKey) {
      throw new TypeError(`TwoPay: a ${KEY_PREFIXES[fromKey]} key belongs to the ${fromKey} API, not ${options.environment}`);
    }
    const environment = options.environment ?? fromKey;
    if (!environment) throw new TypeError("TwoPay: apiKey must start with tp_live_ or tp_test_ (or pass environment)");
    this.environment = environment;
    this.baseUrl = normalizeBaseUrl(options.baseUrl ?? BASE_URLS[environment]);

    const f = options.fetch ?? globalThis.fetch;
    if (typeof f !== "function") throw new TypeError("TwoPay: no fetch available; use Node.js 20 or newer, or pass options.fetch");
    this.#fetch = f;
    this.#timeoutMs = positive(options.timeoutMs, DEFAULT_TIMEOUT_MS, "timeoutMs");
    this.#maxRetries = retries(options.maxRetries, DEFAULT_MAX_RETRIES);
    const runtime = typeof process !== "undefined" && process.versions?.node ? ` node/${process.versions.node}` : "";
    this.#userAgent = `2pay-sdk-typescript/${SDK_VERSION}${runtime}${options.userAgent ? ` ${options.userAgent}` : ""}`;

    this.rates = { get: (o) => this.#call("getRates", { options: o }) };
    this.quotes = { create: (input, o) => this.#call("createQuote", { body: input, options: o }) };
    this.orders = {
      create: (input, o) => this.#call("createOrder", { body: input, options: o }),
      get: (id, o) => this.#call("getOrder", { id, options: o }),
      list: (params, o) => this.#call("listOrders", { query: listQuery(params), options: o }),
      listAll: (params, o) => this.#listAll(params, o),
      submitPayment: (id, input, o) => this.#call("submitPayment", { id, body: input, options: o }),
      cancel: (id, o) => this.#call("cancelOrder", { id, options: o }),
    };
    this.account = { get: (o) => this.#call("getAccount", { options: o }) };
    this.webhooks = { test: (o) => this.#call("testWebhook", { options: o }) };
    this.sandbox = {
      simulate: (id, input, o) => {
        if (this.environment !== "sandbox") {
          return Promise.reject(new TypeError("TwoPay: sandbox.simulate works only with a sandbox (tp_test_) key"));
        }
        return this.#call("simulateOrder", { id, body: input, options: o });
      },
    };
  }

  /**
   * Unix milliseconds, never the same twice for this client: two identical requests in the same
   * millisecond would otherwise carry the same signature, and the API accepts each signature once.
   */
  #timestamp(): number {
    this.#lastTimestamp = Math.max(Date.now(), this.#lastTimestamp + 1);
    return this.#lastTimestamp;
  }

  /** The OpenAPI 3.1 document of the API, as YAML text (not signed). */
  async openApi(options?: RequestOptions): Promise<string> {
    const { text } = await this.#send("getOpenApi", "/v1/openapi.yaml", undefined, options, false);
    return text;
  }

  async *#listAll(params: Omit<ListOrdersParams, "cursor"> = {}, options?: RequestOptions): AsyncGenerator<Order, void, undefined> {
    let cursor: string | undefined;
    do {
      const page = await this.orders.list({ ...params, cursor }, options);
      yield* page.data;
      cursor = page.nextCursor ?? undefined;
    } while (cursor);
  }

  async #call<T>(op: OperationId, req: { id?: string; query?: string; body?: unknown; options?: RequestOptions }): Promise<WithResponse<T>> {
    let path: string = OPERATIONS[op].path;
    if (path.includes("{id}")) path = path.replace("{id}", orderId(req.id));
    const pathWithQuery = path + (req.query ?? "");
    const { text, info } = await this.#send(op, pathWithQuery, req.body === undefined ? undefined : JSON.stringify(req.body), req.options, true);
    let parsed: unknown;
    try {
      parsed = JSON.parse(text);
    } catch {
      throw new TwoPayError(`2Pay answered ${op} with a body that is not JSON (request ${info.requestId ?? "unknown"})`);
    }
    if (parsed === null || typeof parsed !== "object") {
      throw new TwoPayError(`2Pay answered ${op} with an unexpected body (request ${info.requestId ?? "unknown"})`);
    }
    Object.defineProperty(parsed, "lastResponse", { value: info, enumerable: false });
    return parsed as WithResponse<T>;
  }

  async #send(
    op: OperationId,
    pathWithQuery: string,
    body: string | undefined,
    options: RequestOptions | undefined,
    signed: boolean
  ): Promise<{ text: string; info: ResponseInfo }> {
    const { method, retrySafe } = OPERATIONS[op];
    const timeoutMs = positive(options?.timeoutMs, this.#timeoutMs, "timeoutMs");
    const maxRetries = retries(options?.maxRetries, this.#maxRetries);
    const signal = options?.signal;
    for (let attempt = 0; ; attempt++) {
      signal?.throwIfAborted();
      const headers: Record<string, string> = { Accept: "application/json", "User-Agent": this.#userAgent };
      if (body !== undefined) headers["Content-Type"] = "application/json";
      if (signed) {
        // A fresh timestamp, so a fresh signature, on every attempt: the API accepts each once.
        Object.assign(headers, signedHeaders(this.#apiKey, this.#apiSecret, { timestamp: this.#timestamp(), method, pathWithQuery, body: body ?? "" }));
      }

      let response: Response;
      let text: string;
      try {
        ({ response, text } = await this.#fetchOnce(this.baseUrl + pathWithQuery, { method, headers, body }, timeoutMs, signal));
      } catch (err) {
        if (signal?.aborted) throw signal.reason ?? err;
        const failure = err as TwoPayConnectionError;
        if (retrySafe && attempt < maxRetries) {
          await sleep(backoff(attempt), signal);
          continue;
        }
        throw failure;
      }

      const info: ResponseInfo = {
        status: response.status,
        requestId: response.headers.get("X-Request-Id"),
        environment: response.headers.get("X-2Pay-Environment"),
        idempotentReplayed: response.headers.get("Idempotent-Replayed") === "true",
      };
      if (response.ok) return { text, info };

      const error = apiError(response.status, text, info);
      if (attempt < maxRetries && retryable(error, retrySafe)) {
        const wait = retryAfter(response.headers.get("Retry-After")) ?? backoff(attempt);
        if (wait <= MAX_RETRY_AFTER_MS) {
          await sleep(wait, signal);
          continue;
        }
      }
      throw error;
    }
  }

  async #fetchOnce(
    url: string,
    init: { method: string; headers: Record<string, string>; body: string | undefined },
    timeoutMs: number,
    signal: AbortSignal | undefined
  ): Promise<{ response: Response; text: string }> {
    const controller = new AbortController();
    let timedOut = false;
    const timer = setTimeout(() => {
      timedOut = true;
      controller.abort();
    }, timeoutMs);
    const onAbort = () => controller.abort(signal?.reason);
    signal?.addEventListener("abort", onAbort, { once: true });
    try {
      const response = await this.#fetch(url, { ...init, signal: controller.signal, redirect: "error" });
      const text = await response.text();
      return { response, text };
    } catch (err) {
      if (signal?.aborted) throw err;
      throw new TwoPayConnectionError(
        timedOut ? `No answer from 2Pay within ${timeoutMs} ms` : `Could not reach 2Pay: ${(err as Error)?.message ?? String(err)}`,
        { cause: err, timedOut }
      );
    } finally {
      clearTimeout(timer);
      signal?.removeEventListener("abort", onAbort);
    }
  }
}

function normalizeBaseUrl(raw: string): string {
  let url: URL;
  try {
    url = new URL(raw);
  } catch {
    throw new TypeError(`TwoPay: baseUrl is not a URL: ${raw}`);
  }
  if (url.protocol !== "https:" && url.protocol !== "http:") throw new TypeError("TwoPay: baseUrl must be http(s)");
  const path = url.pathname.replace(/\/+$/, "");
  if ((path !== "" && path !== "/v1") || url.search || url.hash) {
    throw new TypeError("TwoPay: baseUrl must be the API's origin, e.g. https://api.2pay.az (optionally ending in /v1)");
  }
  return url.origin;
}

function orderId(id: string | undefined): string {
  if (typeof id !== "string" || !ORDER_ID.test(id) || id === "." || id === "..") {
    throw new TypeError(`TwoPay: an order id is a 2Pay order id or your clientOrderId (1–64 of A-Z a-z 0-9 . _ : -), got ${JSON.stringify(id)}`);
  }
  return id;
}

function listQuery(params: ListOrdersParams | undefined): string {
  const parts: string[] = [];
  if (params?.status !== undefined) parts.push(`status=${encodeURIComponent(params.status)}`);
  if (params?.limit !== undefined) parts.push(`limit=${encodeURIComponent(String(params.limit))}`);
  if (params?.cursor !== undefined && params.cursor !== "") parts.push(`cursor=${encodeURIComponent(params.cursor)}`);
  return parts.length ? `?${parts.join("&")}` : "";
}

function apiError(status: number, text: string, info: ResponseInfo): TwoPayApiError {
  let code = `HTTP_${status}`;
  let message = text.trim().slice(0, 200) || `2Pay answered HTTP ${status}`;
  try {
    const body = JSON.parse(text) as { error?: { code?: unknown; message?: unknown } };
    if (typeof body?.error?.code === "string") code = body.error.code;
    if (typeof body?.error?.message === "string") message = body.error.message;
  } catch {
    // Not the API's JSON (a proxy's page, for example): keep the status.
  }
  return new TwoPayApiError({ status, code, message, requestId: info.requestId, environment: info.environment });
}

/**
 * 429 and 503 RATE_UNAVAILABLE are refused before anything happens, so every call may repeat
 * them; other server errors only calls that are safe to send twice.
 */
function retryable(error: TwoPayApiError, retrySafe: boolean): boolean {
  if (error.status === 429 || error.code === "RATE_UNAVAILABLE") return true;
  return retrySafe && [500, 502, 503, 504].includes(error.status);
}

function retryAfter(header: string | null): number | undefined {
  if (!header) return undefined;
  const seconds = Number(header);
  if (Number.isFinite(seconds) && seconds >= 0) return seconds * 1000;
  const date = Date.parse(header);
  return Number.isNaN(date) ? undefined : Math.max(0, date - Date.now());
}

function backoff(attempt: number): number {
  const base = Math.min(500 * 2 ** attempt, 8_000);
  return base / 2 + Math.random() * (base / 2);
}

function sleep(ms: number, signal: AbortSignal | undefined): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) return reject(signal.reason);
    const timer = setTimeout(() => {
      signal?.removeEventListener("abort", onAbort);
      resolve();
    }, ms);
    const onAbort = () => {
      clearTimeout(timer);
      reject(signal?.reason);
    };
    signal?.addEventListener("abort", onAbort, { once: true });
  });
}

function positive(value: number | undefined, fallback: number, name: string): number {
  if (value === undefined) return fallback;
  if (!Number.isFinite(value) || value <= 0) throw new TypeError(`TwoPay: ${name} must be a positive number`);
  return value;
}

function retries(value: number | undefined, fallback: number): number {
  if (value === undefined) return fallback;
  if (!Number.isInteger(value) || value < 0 || value > 10) throw new TypeError("TwoPay: maxRetries must be a whole number from 0 to 10");
  return value;
}
