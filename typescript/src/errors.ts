/** Stable error codes of the API (`ErrorCode` in the OpenAPI document). */
export const ERROR_CODES = [
  "VALIDATION_ERROR",
  "UNAUTHENTICATED",
  "INVALID_SIGNATURE",
  "FORBIDDEN",
  "NOT_FOUND",
  "QUOTE_NOT_FOUND",
  "ORDER_NOT_FOUND",
  "QUOTE_EXPIRED",
  "QUOTE_ALREADY_USED",
  "IDEMPOTENCY_CONFLICT",
  "ORDER_EXPIRED",
  "ORDER_NOT_AWAITING_PAYMENT",
  "ORDER_NOT_REVIEWABLE",
  "ORDER_NOT_CANCELLABLE",
  "TX_ALREADY_USED",
  "AMOUNT_BUSY",
  "ORDERS_PAUSED",
  "AMOUNT_OUT_OF_RANGE",
  "LIMIT_EXCEEDED",
  "UNSUPPORTED_ASSET",
  "UNSUPPORTED_NETWORK",
  "INVALID_ADDRESS",
  "RATE_LIMITED",
  "INTERNAL_ERROR",
  "RATE_UNAVAILABLE",
  "SERVICE_UNAVAILABLE",
] as const;

/**
 * A known error code. The type also accepts any other string, so a code 2Pay adds later
 * still reaches you (`err.code === "SOMETHING_NEW"` compiles).
 */
export type ErrorCode = (typeof ERROR_CODES)[number] | (string & {});

/** Every error this SDK throws, other than `TypeError` for a wrong argument or option. */
export class TwoPayError extends Error {
  constructor(message: string, options?: { cause?: unknown }) {
    super(message, options);
    this.name = "TwoPayError";
  }
}

/** The API answered with an error (`{"error": {"code", "message"}}`). */
export class TwoPayApiError extends TwoPayError {
  /** HTTP status, e.g. 409. */
  readonly status: number;
  /** Stable code, e.g. `QUOTE_EXPIRED`; `HTTP_<status>` when the answer had no error body. */
  readonly code: ErrorCode;
  /** `X-Request-Id` of the answer: quote it when you contact 2Pay. */
  readonly requestId: string | null;
  /** `X-2Pay-Environment` of the answer: `live` or `sandbox`. */
  readonly environment: string | null;

  constructor(init: { status: number; code: ErrorCode; message: string; requestId: string | null; environment: string | null }) {
    super(init.message);
    this.name = "TwoPayApiError";
    this.status = init.status;
    this.code = init.code;
    this.requestId = init.requestId;
    this.environment = init.environment;
  }
}

/** The request did not get an answer: the connection failed or the timeout passed. */
export class TwoPayConnectionError extends TwoPayError {
  /** `true` when the timeout ended the request. */
  readonly timedOut: boolean;

  constructor(message: string, options: { cause?: unknown; timedOut: boolean }) {
    super(message, { cause: options.cause });
    this.name = "TwoPayConnectionError";
    this.timedOut = options.timedOut;
  }
}

export type WebhookFailure = "missing_header" | "invalid_signature" | "timestamp_out_of_range" | "invalid_body";

/** A webhook delivery failed verification: do not trust it, answer 400. */
export class TwoPayWebhookError extends TwoPayError {
  readonly reason: WebhookFailure;

  constructor(reason: WebhookFailure, message: string) {
    super(message);
    this.name = "TwoPayWebhookError";
    this.reason = reason;
  }
}
