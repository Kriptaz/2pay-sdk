import { TwoPayWebhookError } from "./errors.js";
import { signaturesEqual, signWebhook } from "./signing.js";
import type { WebhookEvent } from "./types.js";

/** Headers as Fetch (`Headers`), Node's `req.headers`, Express or a plain object give them. */
export type HeadersLike = { get(name: string): string | null } | Record<string, string | string[] | undefined>;

export interface VerifyWebhookOptions {
  /** The raw request body exactly as received, before any JSON parsing. */
  payload: string | Uint8Array;
  headers: HeadersLike;
  /** Your webhook signing secret (`whsec_…`), shown once when 2Pay set up the webhook. */
  secret: string;
  /** How far `X-2Pay-Timestamp` may be from now, in milliseconds (default 5 minutes). */
  toleranceMs?: number;
  /** The current time in milliseconds (for tests). */
  now?: number;
}

/** 5 minutes, as the API's own signature window. */
export const DEFAULT_WEBHOOK_TOLERANCE_MS = 5 * 60 * 1000;

function header(headers: HeadersLike, name: string): string | undefined {
  if (typeof (headers as { get?: unknown }).get === "function") {
    return (headers as { get(name: string): string | null }).get(name) ?? undefined;
  }
  const wanted = name.toLowerCase();
  for (const [key, value] of Object.entries(headers as Record<string, string | string[] | undefined>)) {
    if (key.toLowerCase() === wanted) return Array.isArray(value) ? value[0] : value;
  }
  return undefined;
}

/**
 * Checks a webhook delivery from 2Pay and returns its event. Throws `TwoPayWebhookError` when
 * a signing header is missing, the signature does not match the raw body, the timestamp is
 * more than `toleranceMs` from now, or the body is not an event. Deduplicate on the event's
 * `id` (the same as `X-2Pay-Event-Id`): deliveries can repeat and arrive out of order.
 */
export function verifyWebhook(options: VerifyWebhookOptions): WebhookEvent {
  const { payload, headers, secret } = options;
  if (!secret) throw new TypeError("verifyWebhook: secret is required");
  const timestamp = header(headers, "X-2Pay-Timestamp")?.trim();
  const signature = header(headers, "X-2Pay-Signature")?.trim();
  if (!timestamp || !signature) {
    throw new TwoPayWebhookError("missing_header", "The X-2Pay-Timestamp and X-2Pay-Signature headers are required");
  }
  if (!/^\d{1,16}$/.test(timestamp)) {
    throw new TwoPayWebhookError("timestamp_out_of_range", "X-2Pay-Timestamp is not unix time in milliseconds");
  }
  if (!signaturesEqual(signature, signWebhook(secret, timestamp, payload))) {
    throw new TwoPayWebhookError("invalid_signature", "The webhook signature does not match the body");
  }
  const tolerance = options.toleranceMs ?? DEFAULT_WEBHOOK_TOLERANCE_MS;
  if (Math.abs((options.now ?? Date.now()) - Number(timestamp)) > tolerance) {
    throw new TwoPayWebhookError("timestamp_out_of_range", "The webhook timestamp is too far from now");
  }
  let event: unknown;
  try {
    event = JSON.parse(typeof payload === "string" ? payload : new TextDecoder("utf-8", { fatal: true }).decode(payload));
  } catch {
    throw new TwoPayWebhookError("invalid_body", "The webhook body is not valid JSON");
  }
  const e = event as Partial<WebhookEvent> | null;
  if (!e || typeof e !== "object" || typeof e.id !== "string" || typeof e.type !== "string" || typeof e.data !== "object" || e.data === null) {
    throw new TwoPayWebhookError("invalid_body", "The webhook body is not a 2Pay event");
  }
  return e as WebhookEvent;
}
