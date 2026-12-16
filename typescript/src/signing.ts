import { createHash, createHmac, timingSafeEqual } from "node:crypto";

/** What a request is signed over. `pathWithQuery` is the path and query exactly as sent. */
export interface SignableRequest {
  /** Unix time in milliseconds. */
  timestamp: number;
  method: string;
  /** e.g. `/v1/orders?limit=20`. */
  pathWithQuery: string;
  /** The raw request body; `""` when there is none. */
  body: string | Uint8Array;
}

/** Hex SHA-256 of the body (of the empty string when there is none). */
export function sha256Hex(body: string | Uint8Array): string {
  return createHash("sha256").update(body).digest("hex");
}

/** The four lines a request signature covers, joined with `\n`. */
export function canonicalRequest(req: SignableRequest): string {
  return [String(req.timestamp), req.method.toUpperCase(), req.pathWithQuery, sha256Hex(req.body)].join("\n");
}

/** `X-Signature`: hex(HMAC-SHA256(secret, canonical request)). */
export function signRequest(secret: string, req: SignableRequest): string {
  return createHmac("sha256", secret).update(canonicalRequest(req)).digest("hex");
}

/** The three signing headers for a request. */
export function signedHeaders(apiKey: string, secret: string, req: SignableRequest): Record<string, string> {
  return {
    "X-Api-Key": apiKey,
    "X-Timestamp": String(req.timestamp),
    "X-Signature": signRequest(secret, req),
  };
}

/** `X-2Pay-Signature` of a webhook: hex(HMAC-SHA256(webhook secret, "<timestamp>.<raw body>")). */
export function signWebhook(secret: string, timestamp: number | string, payload: string | Uint8Array): string {
  return createHmac("sha256", secret).update(`${timestamp}.`).update(payload).digest("hex");
}

/** Constant-time comparison of two hex signatures (case-insensitive). */
export function signaturesEqual(a: string, b: string): boolean {
  const left = Buffer.from(a.toLowerCase(), "utf8");
  const right = Buffer.from(b.toLowerCase(), "utf8");
  return left.length === right.length && timingSafeEqual(left, right);
}
