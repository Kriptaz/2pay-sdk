// Property-based tests: fast-check feeds the signing and webhook code thousands of
// generated inputs (any secret, path, body, header or byte string) and checks rules that
// must hold for all of them, the way a fuzzer looks for the input that breaks them.
import fc from "fast-check";
import { describe, expect, it } from "vitest";
import {
  canonicalRequest,
  signRequest,
  signWebhook,
  TwoPayWebhookError,
  verifyWebhook,
  type SignableRequest,
} from "../src/index.js";
import { signaturesEqual } from "../src/signing.js";

const RUNS = { numRuns: 500 };
const NOW = 1_765_000_000_000;

const secret = fc.string({ minLength: 1, maxLength: 64, unit: "grapheme" });
const method = fc.constantFrom("GET", "POST", "PUT", "PATCH", "DELETE");
// A path and query as sent on the wire: printable ASCII without spaces or line breaks.
const pathWithQuery = fc
  .stringMatching(/^[A-Za-z0-9\-._~!$&'()*+,;=:@%/?]{0,120}$/)
  .map((rest) => `/v1/${rest}`);
const body = fc.oneof(fc.constant(""), fc.string({ maxLength: 400, unit: "grapheme" }), fc.json());
const request: fc.Arbitrary<SignableRequest> = fc.record({
  timestamp: fc.integer({ min: 0, max: 9_999_999_999_999 }),
  method,
  pathWithQuery,
  body,
});
const event = fc.record({
  id: fc.uuid(),
  type: fc.constantFrom("order.updated", "ping"),
  createdAt: fc.date({ noInvalidDate: true }).map((d) => d.toISOString()),
  data: fc.dictionary(fc.string({ minLength: 1, maxLength: 12 }), fc.jsonValue()),
});

/** Every way verifyWebhook may refuse a delivery; anything else thrown is a bug. */
function refusal(fn: () => unknown): string | undefined {
  try {
    fn();
    return undefined;
  } catch (err) {
    expect(err).toBeInstanceOf(TwoPayWebhookError);
    return (err as TwoPayWebhookError).reason;
  }
}

describe("request signing, for any input", () => {
  it("covers exactly four lines: timestamp, upper-case method, path and query, body hash", () => {
    fc.assert(
      fc.property(request, (req) => {
        const lines = canonicalRequest(req).split("\n");
        expect(lines).toHaveLength(4);
        expect(lines[0]).toBe(String(req.timestamp));
        expect(lines[1]).toBe(req.method.toUpperCase());
        expect(lines[2]).toBe(req.pathWithQuery);
        expect(lines[3]).toMatch(/^[0-9a-f]{64}$/);
      }),
      RUNS,
    );
  });

  it("gives the same 64-hex signature for a body as text or as its UTF-8 bytes, and for any method case", () => {
    fc.assert(
      fc.property(secret, request, (key, req) => {
        const signature = signRequest(key, req);
        expect(signature).toMatch(/^[0-9a-f]{64}$/);
        const text = typeof req.body === "string" ? req.body : new TextDecoder().decode(req.body);
        expect(signRequest(key, { ...req, body: new TextEncoder().encode(text) })).toBe(signature);
        expect(signRequest(key, { ...req, method: req.method.toLowerCase() })).toBe(signature);
      }),
      RUNS,
    );
  });

  it("changes the signature when the timestamp, path, body or secret changes", () => {
    fc.assert(
      fc.property(secret, request, fc.string({ minLength: 1, maxLength: 8 }), (key, req, extra) => {
        const signature = signRequest(key, req);
        expect(signRequest(key, { ...req, timestamp: req.timestamp + 1 })).not.toBe(signature);
        expect(signRequest(key, { ...req, pathWithQuery: `${req.pathWithQuery}x` })).not.toBe(signature);
        expect(signRequest(key, { ...req, body: `${String(req.body)}${extra}` })).not.toBe(signature);
        expect(signRequest(`${key}${extra}`, req)).not.toBe(signature);
      }),
      RUNS,
    );
  });
});

describe("signature comparison, for any pair of strings", () => {
  it("never throws on any text and always matches itself", () => {
    fc.assert(
      fc.property(fc.string({ maxLength: 80, unit: "binary" }), fc.string({ maxLength: 80, unit: "binary" }), (a, b) => {
        expect(signaturesEqual(a, a)).toBe(true);
        expect(typeof signaturesEqual(a, b)).toBe("boolean");
      }),
      RUNS,
    );
  });

  it("matches hex signatures in any letter case and refuses every other hex string", () => {
    const hex = fc.stringMatching(/^[0-9a-fA-F]{0,64}$/);
    fc.assert(
      fc.property(hex, hex, (a, b) => {
        expect(signaturesEqual(a, a.toUpperCase())).toBe(true);
        expect(signaturesEqual(a, b)).toBe(a.toLowerCase() === b.toLowerCase());
      }),
      RUNS,
    );
  });
});

describe("webhook verification, for any delivery", () => {
  it("accepts every event 2Pay signs within the time window and returns it as sent", () => {
    fc.assert(
      fc.property(secret, event, fc.integer({ min: -299_000, max: 299_000 }), (key, e, skew) => {
        const payload = JSON.stringify(e);
        const timestamp = String(NOW + skew);
        const headers = { "X-2Pay-Timestamp": timestamp, "X-2Pay-Signature": signWebhook(key, timestamp, payload) };
        // JSON has no -0, so the event comes back as JSON.parse gives it.
        const parsed: unknown = JSON.parse(payload);
        expect(verifyWebhook({ payload, headers, secret: key, now: NOW })).toEqual(parsed);
        expect(verifyWebhook({ payload: new TextEncoder().encode(payload), headers: new Headers(headers), secret: key, now: NOW })).toEqual(parsed);
      }),
      RUNS,
    );
  });

  it("refuses a body, signature or secret that was changed after signing", () => {
    fc.assert(
      fc.property(secret, event, fc.nat(), fc.string({ minLength: 1, maxLength: 4 }), (key, e, at, extra) => {
        const payload = JSON.stringify(e);
        const timestamp = String(NOW);
        const signature = signWebhook(key, timestamp, payload);
        const verify = (p: string, s: string, k = key) =>
          refusal(() => verifyWebhook({ payload: p, headers: { "x-2pay-timestamp": timestamp, "x-2pay-signature": s }, secret: k, now: NOW }));
        const i = at % payload.length;
        const flipped = payload.slice(0, i) + (payload[i] === "a" ? "b" : "a") + payload.slice(i + 1);
        expect(verify(flipped, signature)).toBe("invalid_signature");
        const j = at % signature.length;
        const badSignature = signature.slice(0, j) + (signature[j] === "0" ? "1" : "0") + signature.slice(j + 1);
        expect(verify(payload, badSignature)).toBe("invalid_signature");
        expect(verify(payload, signature, `${key}${extra}`)).toBe("invalid_signature");
      }),
      RUNS,
    );
  });

  it("refuses a correctly signed delivery outside the time window", () => {
    fc.assert(
      fc.property(secret, event, fc.integer({ min: 300_001, max: 10 ** 12 }), fc.boolean(), (key, e, distance, late) => {
        const payload = JSON.stringify(e);
        const timestamp = String(late ? NOW - distance : NOW + distance);
        const headers = { "x-2pay-timestamp": timestamp, "x-2pay-signature": signWebhook(key, timestamp, payload) };
        expect(refusal(() => verifyWebhook({ payload, headers, secret: key, now: NOW }))).toBe("timestamp_out_of_range");
      }),
      RUNS,
    );
  });

  it("only ever refuses arbitrary headers and bytes with a TwoPayWebhookError", () => {
    const headerValue = fc.option(fc.string({ maxLength: 80, unit: "binary" }), { nil: undefined });
    fc.assert(
      fc.property(
        secret,
        fc.oneof(fc.string({ maxLength: 300, unit: "binary" }), fc.uint8Array({ maxLength: 300 })),
        headerValue,
        headerValue,
        (key, payload, timestamp, signature) => {
          const headers = { "x-2pay-timestamp": timestamp, "x-2pay-signature": signature };
          const reason = refusal(() => verifyWebhook({ payload, headers, secret: key, now: NOW }));
          expect(reason).toBeDefined();
        },
      ),
      RUNS,
    );
  });

  it("checks the event's shape once the signature is right, whatever the signed body holds", () => {
    fc.assert(
      fc.property(secret, fc.oneof(fc.json(), fc.string({ maxLength: 200 })), (key, payload) => {
        const timestamp = String(NOW);
        const headers = { "x-2pay-timestamp": timestamp, "x-2pay-signature": signWebhook(key, timestamp, payload) };
        const reason = refusal(() => verifyWebhook({ payload, headers, secret: key, now: NOW }));
        expect(reason === undefined || reason === "invalid_body").toBe(true);
      }),
      RUNS,
    );
  });
});
