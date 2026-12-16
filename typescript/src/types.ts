/**
 * Types of the 2Pay B2B API v1, as openapi/openapi.yaml describes them
 * (served at https://api.2pay.az/v1/openapi.yaml). Money and rates are decimal strings:
 * AZN with 2 decimals, USDT with 6, never JavaScript numbers.
 */

/** Networks, in 2Pay's order (`Network` in the OpenAPI document). */
export const NETWORKS = ["TRC20", "BEP20", "SOL", "ARBITRUM", "AVAXC", "TON", "ERC20", "MANTLE"] as const;
export type Network = (typeof NETWORKS)[number];

export const SIDES = ["buy", "sell"] as const;
/** `buy`: you pay AZN and receive USDT. `sell`: you send USDT and receive AZN. */
export type Side = (typeof SIDES)[number];

export const ORDER_STATUSES = ["pending_payment", "payment_submitted", "completed", "rejected", "expired", "cancelled"] as const;
/**
 * `pending_payment` → `payment_submitted` → `completed` | `rejected`;
 * `pending_payment` → `expired` | `cancelled`.
 */
export type OrderStatus = (typeof ORDER_STATUSES)[number];

/** Statuses an order never leaves. */
export const FINAL_ORDER_STATUSES: readonly OrderStatus[] = ["completed", "rejected", "expired", "cancelled"];

export type Currency = "AZN" | "USDT";

/** A decimal string such as `"1700.00"`. */
export type Decimal = string;

export interface Money {
  /** AZN with 2 decimals, USDT with 6. */
  amount: Decimal;
  currency: Currency;
}

export interface Fees {
  /** Network fee in USDT (taken from the USDT you receive on a buy, from the USDT you send on a sell). */
  network: Money;
  /** Platform fee as a fraction: `"0.015"` is 1.5%. */
  platformRate: Decimal;
}

export interface SideRates {
  /** AZN per 1 USDT. */
  rate: Decimal;
  platformRate: Decimal;
  /** Network fee in USDT per network id, for every network (also those not offered now). */
  networkFees: Partial<Record<Network, Decimal>>;
  /** Smallest order in USDT: for a buy the USDT received after fees, for a sell the USDT sent. */
  minUsdt: Decimal;
}

export interface Rates {
  buy: SideRates;
  sell: SideRates;
  /** Networks you can buy USDT on now. */
  buyNetworks: Network[];
  /** Networks you can sell USDT on now. */
  sellNetworks: Network[];
  /** `true` while 2Pay has paused new quotes and orders (`409 ORDERS_PAUSED`). */
  ordersPaused: boolean;
  fetchedAt: string;
}

export interface QuoteInput {
  side: Side;
  /** AZN with up to 2 decimals for a buy, USDT with up to 6 decimals for a sell, as a string. */
  amount: Decimal;
  network: Network;
}

export interface Quote {
  id: string;
  side: Side;
  network: Network;
  /** What you pay: AZN for a buy, USDT for a sell. */
  send: Money;
  /** What you get, after fees. */
  receive: Money;
  /** AZN per 1 USDT. */
  rate: Decimal;
  fees: Fees;
  /** 5 minutes after the quote was made. */
  expiresAt: string;
}

export interface OrderInput {
  quoteId: string;
  /** Your unique id for the order (idempotency key): 1–64 of `A-Z a-z 0-9 . _ : -`. */
  clientOrderId: string;
  /** Buy only, required: where 2Pay sends the USDT. Leave it out for a sell. */
  walletAddress?: string;
}

/** A buy reports the bank transfer `reference`, a sell the USDT `txHash`. */
export type PaymentInput = { reference: string; txHash?: never } | { txHash: string; reference?: never };

export const SIMULATE_ACTIONS = ["complete", "reject", "expire", "pause_deposit", "resume_deposit"] as const;
export type SimulateAction = (typeof SIMULATE_ACTIONS)[number];

/** What `sandbox.simulate` does to a sandbox order. */
export type SimulateInput =
  | {
      action: "complete";
      /** Sell only: the USDT that arrived (default: the ordered amount). */
      usdtReceived?: Decimal;
    }
  | {
      action: "reject";
      /** 3–500 characters; default `Rejected by the 2Pay sandbox simulator`. */
      reason?: string;
    }
  | { action: "expire" }
  | { action: "pause_deposit" }
  | { action: "resume_deposit" };

export interface PaymentInstructions {
  /** `bank_transfer` (buy) or `crypto_deposit` (sell). */
  method: "bank_transfer" | "crypto_deposit";
  /** Exactly what to pay. */
  amount: Money;
  /** bank_transfer: 2Pay's bank account to transfer the AZN to. */
  bankAccount?: string;
  /** bank_transfer: put it in the transfer description. */
  reference?: string;
  /** crypto_deposit: the network to send on. */
  network?: Network;
  /** crypto_deposit: 2Pay's deposit address on `network`. */
  address?: string;
  /** crypto_deposit only, present only when `true`: do not send USDT to `address` now. */
  paused?: boolean;
}

/** What 2Pay paid for a completed sell. */
export interface Payout {
  /** The AZN paid to your payout account. */
  amount: Money;
  /** The USDT that AZN was paid for. */
  usdt: Money;
  /** `true` when 2Pay paid for the USDT that arrived instead of the order's amount. */
  adjusted: boolean;
}

export interface Order {
  id: string;
  /** 2Pay's reference, e.g. `2P-7K4M9QXR`. */
  reference: string;
  clientOrderId: string;
  side: Side;
  status: OrderStatus;
  network: Network;
  /** Buy; `null` for a sell. */
  walletAddress: string | null;
  /** What you pay as ordered; it never changes. */
  send: Money;
  /** What you get as ordered, after fees; it never changes. See `payout` for a completed sell. */
  receive: Money;
  rate: Decimal;
  fees: Fees;
  paymentInstructions: PaymentInstructions;
  /** Buy: the bank transfer reference you reported. */
  paymentReference: string | null;
  /** Sell: the transaction hash you reported. */
  depositTxHash: string | null;
  /** Buy: the USDT transfer to you, once recorded. */
  payoutTxHash: string | null;
  /** Sell, once `completed`: what 2Pay paid. */
  payout: Payout | null;
  rejectionReason: string | null;
  /** 2 hours after the order was created. */
  paymentDeadline: string;
  createdAt: string;
  updatedAt: string;
}

export interface OrderPage {
  data: Order[];
  /** Pass it as `cursor` for the next page; `null` on the last page. */
  nextCursor: string | null;
}

export interface ListOrdersParams {
  /** Only orders with this status. */
  status?: OrderStatus;
  /** Page size, 1–100 (default 50). */
  limit?: number;
  /** `nextCursor` of the previous page. */
  cursor?: string;
}

export interface ApiKey {
  /** Key id, sent as `X-Api-Key`. */
  id: string;
  label: string;
  /** Allowed client addresses as CIDRs; empty allows any IP. */
  allowedIps: string[];
  createdAt: string;
  lastUsedAt: string | null;
  revokedAt: string | null;
}

export type CompanyKind = "bank" | "fintech" | "payment_provider" | "crypto_business" | "other";

export interface Account {
  id: string;
  name: string;
  status: "active" | "suspended";
  /** Where 2Pay pays AZN for your sell orders (the account in use). */
  payoutAccount: string | null;
  maxOrderAzn: Decimal;
  dailyLimitAzn: Decimal;
  webhookUrl: string | null;
  createdAt: string;
  kind: CompanyKind | null;
  taxId: string | null;
  contactEmail: string | null;
  /** Every key, revoked ones included, oldest first. */
  keys: ApiKey[];
}

export interface WebhookTestResult {
  /** Your endpoint answered 2xx. */
  delivered: boolean;
  /** Your endpoint's HTTP status, if it answered. */
  status: number | null;
  /** Why it was not delivered. */
  error: string | null;
}

export const WEBHOOK_CHANGES = ["deposit_paused", "deposit_resumed"] as const;
export type WebhookChange = (typeof WEBHOOK_CHANGES)[number];

/** An order was created, its status changed, or its deposit address was paused or resumed. */
export interface OrderUpdatedEvent {
  /** `evt_<n>`; deduplicate on it. */
  id: string;
  type: "order.updated";
  createdAt: string;
  data: {
    /** The status this event reports. */
    status: OrderStatus;
    /** The order when the event was queued (it can already show a later status). */
    order: Order;
    /** Set only on a sell order's pause events; `status` is then the order's current status. */
    change?: WebhookChange;
  };
}

/** Sent once by `POST /v1/webhooks/test`. */
export interface PingEvent {
  /** `evt_test_<hex>`. */
  id: string;
  type: "ping";
  createdAt: string;
  data: Record<string, never>;
}

export type WebhookEvent = OrderUpdatedEvent | PingEvent;
