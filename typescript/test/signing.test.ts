import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import {
  canonicalRequest,
  sha256Hex,
  signedHeaders,
  signRequest,
  signWebhook,
  TwoPayWebhookError,
  verifyWebhook,
} from "../src/index.js";

// Shared by every SDK; the 2Pay API's own tests check the same file
// against the server's own signing.
const vectors = JSON.parse(readFileSync(join(dirname(fileURLToPath(import.meta.url)), "..", "..", "testdata", "signing-vectors.json"), "utf8")) as {
  requests: { name: string; secret: string; timestamp: number; method: string; pathWithQuery: string; body: string; bodySha256: string; canonical: string; signature: string }[];
  webhooks: { name: string; secret: string; timestamp: number; body: string; signature: string }[];
};

describe("request signing", () => {
  it.each(vectors.requests)("matches the shared vector: $name", (v) => {
    const req = { timestamp: v.timestamp, method: v.method, pathWithQuery: v.pathWithQuery, body: v.body };
    expect(sha256Hex(v.body)).toBe(v.bodySha256);
    expect(canonicalRequest(req)).toBe(v.canonical);
    expect(signRequest(v.secret, req)).toBe(v.signature);
    expect(signRequest(v.secret, { ...req, body: new TextEncoder().encode(v.body) })).toBe(v.signature);
    expect(signedHeaders("tp_test_k", v.secret, req)).toEqual({ "X-Api-Key": "tp_test_k", "X-Timestamp": String(v.timestamp), "X-Signature": v.signature });
  });
});

describe("webhook verification", () => {
  const [first, second] = vectors.webhooks;

  it.each(vectors.webhooks)("matches the shared vector: $name", (v) => {
    expect(signWebhook(v.secret, v.timestamp, v.body)).toBe(v.signature);
    const event = verifyWebhook({
      payload: v.body,
      headers: { "x-2pay-timestamp": String(v.timestamp), "x-2pay-signature": v.signature },
      secret: v.secret,
      now: v.timestamp + 1000,
    });
    expect(event).toEqual(JSON.parse(v.body));
  });

  it("takes Fetch Headers, Node's lower-case headers, any letter case and bytes", () => {
    const v = first!;
    const now = v.timestamp;
    const headers = new Headers({ "X-2Pay-Timestamp": String(v.timestamp), "X-2Pay-Signature": v.signature });
    expect(verifyWebhook({ payload: v.body, headers, secret: v.secret, now }).id).toBe("evt_1042");
    expect(verifyWebhook({ payload: Buffer.from(v.body), headers: { "X-2PAY-TIMESTAMP": [String(v.timestamp)], "X-2Pay-Signature": v.signature.toUpperCase() }, secret: v.secret, now }).type).toBe("order.updated");
    expect(verifyWebhook({ payload: new TextEncoder().encode(second!.body), headers: { "x-2pay-timestamp": String(second!.timestamp), "x-2pay-signature": second!.signature }, secret: second!.secret, now: second!.timestamp }).type).toBe("ping");
  });

  const failure = (fn: () => unknown) => {
    try {
      fn();
    } catch (err) {
      expect(err).toBeInstanceOf(TwoPayWebhookError);
      return (err as TwoPayWebhookError).reason;
    }
    throw new Error("verified");
  };

  it("refuses a missing header, another body, another secret and an old or future timestamp", () => {
    const v = first!;
    const ok = { payload: v.body, headers: { "x-2pay-timestamp": String(v.timestamp), "x-2pay-signature": v.signature }, secret: v.secret, now: v.timestamp };
    expect(failure(() => verifyWebhook({ ...ok, headers: { "x-2pay-timestamp": String(v.timestamp) } }))).toBe("missing_header");
    // A body parsed and serialized again is not the body that was signed.
    expect(failure(() => verifyWebhook({ ...ok, payload: JSON.stringify(JSON.parse(v.body), null, 1) }))).toBe("invalid_signature");
    expect(failure(() => verifyWebhook({ ...ok, secret: "whsec_other" }))).toBe("invalid_signature");
    expect(failure(() => verifyWebhook({ ...ok, headers: { ...ok.headers, "x-2pay-signature": v.signature.slice(2) } }))).toBe("invalid_signature");
    expect(failure(() => verifyWebhook({ ...ok, now: v.timestamp + 5 * 60 * 1000 + 1 }))).toBe("timestamp_out_of_range");
    expect(failure(() => verifyWebhook({ ...ok, now: v.timestamp - 5 * 60 * 1000 - 1 }))).toBe("timestamp_out_of_range");
    expect(verifyWebhook({ ...ok, now: v.timestamp + 9 * 60 * 1000, toleranceMs: 10 * 60 * 1000 }).id).toBe("evt_1042");
    expect(failure(() => verifyWebhook({ ...ok, headers: { ...ok.headers, "x-2pay-timestamp": "soon" } }))).toBe("timestamp_out_of_range");
    expect(() => verifyWebhook({ ...ok, secret: "" })).toThrow(TypeError);
  });

  it("refuses a correctly signed body that is not an event", () => {
    const ts = Date.now();
    for (const body of ["not json", "[]", '{"id":"evt_1"}']) {
      const headers = { "x-2pay-timestamp": String(ts), "x-2pay-signature": signWebhook("whsec_x", ts, body) };
      expect(failure(() => verifyWebhook({ payload: body, headers, secret: "whsec_x" }))).toBe("invalid_body");
    }
  });
});
