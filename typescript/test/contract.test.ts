/**
 * Ties the SDK to the API's own specification, openapi/openapi.yaml: the
 * version it was written for, every operation (method and path, and that the SDK's call
 * sends it there), every enum (error codes, networks, statuses, sandbox actions) and the
 * fields of every type. A change to the API fails here until the SDK follows it.
 */
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { afterAll, beforeAll, describe, expect, it } from "vitest";
import { parse } from "yaml";
import {
  API_VERSION,
  ASSETS,
  ERROR_CODES,
  NETWORKS,
  OPERATIONS,
  ORDER_STATUSES,
  SDK_VERSION,
  SIDES,
  SIMULATE_ACTIONS,
  TwoPay,
  WEBHOOK_CHANGES,
  type OperationId,
} from "../src/index.js";
import { MockApi, OPENAPI_PATH } from "./mockApi.js";

const here = dirname(fileURLToPath(import.meta.url));
interface Schema {
  type?: string | string[];
  enum?: string[];
  required?: string[];
  properties?: Record<string, Schema>;
  items?: Schema;
  $ref?: string;
}
const spec = parse(readFileSync(OPENAPI_PATH, "utf8")) as {
  info: { version: string };
  paths: Record<string, Record<string, { operationId?: string }>>;
  components: { schemas: Record<string, Schema> };
};
const schemas = spec.components.schemas;
const typesSource = readFileSync(join(here, "..", "src", "types.ts"), "utf8");
const pkg = JSON.parse(readFileSync(join(here, "..", "package.json"), "utf8")) as { version: string };

function operations(): { id: string; method: string; path: string }[] {
  return Object.entries(spec.paths).flatMap(([path, item]) =>
    Object.entries(item)
      .filter(([method]) => ["get", "post", "put", "patch", "delete"].includes(method))
      .map(([method, op]) => ({ id: op.operationId!, method: method.toUpperCase(), path }))
  );
}

/** Property names of `export interface <name> { ... }` in src/types.ts, with whether each is optional. */
function interfaceFields(name: string): Map<string, boolean> {
  const start = typesSource.indexOf(`export interface ${name} {`);
  expect(start, `interface ${name} in src/types.ts`).toBeGreaterThanOrEqual(0);
  const body = typesSource.slice(start, typesSource.indexOf("\n}\n", start));
  const fields = new Map<string, boolean>();
  for (const m of body.matchAll(/^ {2}(\w+)(\?)?:/gm)) fields.set(m[1]!, m[2] === "?");
  return fields;
}

describe("OpenAPI contract", () => {
  it("is written for the API's current version", () => {
    expect(API_VERSION).toBe(spec.info.version);
    expect(SDK_VERSION).toBe(pkg.version);
  });

  it("has every operation, at its method and path", () => {
    const expected = Object.fromEntries(operations().map((o) => [o.id, { method: o.method, path: o.path }]));
    const actual = Object.fromEntries(Object.entries(OPERATIONS).map(([id, o]) => [id, { method: o.method, path: o.path }]));
    expect(actual).toEqual(expected);
    // Reads may be repeated after an unknown outcome; of the writes only the idempotent order.
    for (const [id, op] of Object.entries(OPERATIONS)) expect(op.retrySafe, id).toBe(op.method === "GET" || id === "createOrder");
  });

  it("has the API's enums", () => {
    expect([...ERROR_CODES]).toEqual(schemas.ErrorCode!.enum);
    expect([...ASSETS]).toEqual(schemas.Asset!.enum);
    expect([...NETWORKS]).toEqual(schemas.Network!.enum);
    expect([...ORDER_STATUSES]).toEqual(schemas.Status!.enum);
    expect([...SIDES]).toEqual(schemas.Side!.enum);
    expect([...SIMULATE_ACTIONS]).toEqual(schemas.SimulateInput!.properties!.action!.enum);
    expect([...WEBHOOK_CHANGES]).toEqual(schemas.WebhookEvent!.properties!.data!.properties!.change!.enum);
  });

  it.each([
    "Money",
    "Fees",
    "SideRates",
    "AssetRates",
    "Rates",
    "QuoteInput",
    "Quote",
    "OrderInput",
    "PaymentInstructions",
    "Order",
    "Payout",
    "ApiKey",
    "Account",
    "WebhookTestResult",
  ])("types %s with the schema's fields, optional where the schema does not require them", (name) => {
    const schema = schemas[name]!;
    const fields = interfaceFields(name);
    expect([...fields.keys()].sort()).toEqual(Object.keys(schema.properties!).sort());
    for (const [field, optional] of fields) expect(optional, `${name}.${field}`).toBe(!(schema.required ?? []).includes(field));
  });

  it("types the payment notice and the sandbox actions with the schema's fields", () => {
    for (const name of ["PaymentInput", "SimulateInput"]) {
      const start = typesSource.indexOf(`export type ${name} =`);
      const block = typesSource.slice(start, typesSource.indexOf(";\n\n", start));
      for (const field of Object.keys(schemas[name]!.properties!)) expect(block, `${name}.${field}`).toMatch(new RegExp(`\\b${field}\\??:`));
    }
    const event = schemas.WebhookEvent!;
    for (const field of event.required!) expect(typesSource).toMatch(new RegExp(`export interface OrderUpdatedEvent \\{[\\s\\S]*?\\b${field}:`));
  });
});

describe("each SDK call", () => {
  let api: MockApi;
  let client: TwoPay;
  beforeAll(async () => {
    api = await new MockApi().start();
    client = new TwoPay({ apiKey: api.apiKey, apiSecret: api.apiSecret, baseUrl: api.url, maxRetries: 0 });
  });
  afterAll(() => api.stop());

  const calls: Record<OperationId, (c: TwoPay) => Promise<unknown>> = {
    getRates: (c) => c.rates.get(),
    createQuote: (c) => c.quotes.create({ side: "buy", amount: "100.00", network: "TRC20" }),
    createOrder: (c) => c.orders.create({ quoteId: "3c8f5e2a-91d4-4b6e-a7f0-5d2e8c1b9a46", clientOrderId: "c-1", walletAddress: "T" }),
    listOrders: (c) => c.orders.list(),
    getOrder: (c) => c.orders.get("ord-1"),
    submitPayment: (c) => c.orders.submitPayment("ord-1", { reference: "FT-1" }),
    cancelOrder: (c) => c.orders.cancel("ord-1"),
    getAccount: (c) => c.account.get(),
    testWebhook: (c) => c.webhooks.test(),
    simulateOrder: (c) => c.sandbox.simulate("ord-1", { action: "expire" }),
    getOpenApi: (c) => c.openApi(),
  };

  it.each(Object.keys(OPERATIONS) as OperationId[])("%s goes to its method and path", async (id) => {
    const before = api.requests.length;
    await calls[id](client).catch(() => undefined);
    const sent = api.requests.slice(before);
    expect(sent).toHaveLength(1);
    expect(`${sent[0]!.method} ${sent[0]!.url}`).toBe(`${OPERATIONS[id].method} ${OPERATIONS[id].path.replace("{id}", "ord-1")}`);
    const hasBody = sent[0]!.body.length > 0;
    expect(hasBody, "a body exactly when the API takes one").toBe(["createQuote", "createOrder", "submitPayment", "simulateOrder"].includes(id));
  });
});
