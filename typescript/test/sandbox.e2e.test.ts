/**
 * End to end against a real 2Pay sandbox: https://api-sandbox.2pay.az, or a local stack.
 * Skipped unless a sandbox key is set:
 *
 *   TWOPAY_SANDBOX_API_KEY=tp_test_… TWOPAY_SANDBOX_API_SECRET=tps_… \
 *   [TWOPAY_SANDBOX_BASE_URL=http://localhost:8080] npm run test:sandbox
 */
import { randomBytes } from "node:crypto";
import { beforeAll, describe, expect, it } from "vitest";
import { TwoPay, TwoPayApiError, type Network } from "../src/index.js";

const apiKey = process.env.TWOPAY_SANDBOX_API_KEY ?? "";
const apiSecret = process.env.TWOPAY_SANDBOX_API_SECRET ?? "";
const baseUrl = process.env.TWOPAY_SANDBOX_BASE_URL || undefined;
const run = `sdk-ts-${Date.now().toString(36)}`;

/** A receiving wallet that passes the offline checks, per network family. */
const WALLETS: Partial<Record<Network, string>> = {
  TRC20: "TQeQCrrsKMjjGHopKt2rGajrLTMzNJFRYw",
  BEP20: "0x52908400098527886E0F7030069857D2E4169EE7",
  ERC20: "0x52908400098527886E0F7030069857D2E4169EE7",
  ARBITRUM: "0x52908400098527886E0F7030069857D2E4169EE7",
  AVAXC: "0x52908400098527886E0F7030069857D2E4169EE7",
  MANTLE: "0x52908400098527886E0F7030069857D2E4169EE7",
};

function txHashFor(network: Network): string {
  const hex = randomBytes(32).toString("hex");
  if (network === "TRC20" || network === "TON") return hex;
  if (network === "SOL") throw new Error("pick another network");
  return `0x${hex}`;
}

describe.skipIf(!apiKey || !apiSecret)("sandbox end to end", () => {
  // Made in beforeAll: the body of a skipped describe still runs, without a key.
  let client: TwoPay;
  beforeAll(() => {
    client = new TwoPay({ apiKey, apiSecret, baseUrl });
  });

  it("is the sandbox", async () => {
    const rates = await client.rates.get();
    expect(rates.lastResponse.environment).toBe("sandbox");
    expect(rates.buyNetworks.length).toBeGreaterThan(0);
    const account = await client.account.get();
    expect(account.keys.map((k) => k.id)).toContain(apiKey);
  });

  it("buys: quote, order, replay, payment notice, simulated completion", async () => {
    const rates = await client.rates.get();
    const network = (rates.buyNetworks.find((n) => WALLETS[n]) ?? rates.buyNetworks[0]) as Network;
    const quote = await client.quotes.create({ side: "buy", amount: "100.00", network });
    const clientOrderId = `${run}:buy`;
    const order = await client.orders.create({ quoteId: quote.id, clientOrderId, walletAddress: WALLETS[network]! });
    expect(order).toMatchObject({ status: "pending_payment", clientOrderId, side: "buy" });
    const replay = await client.orders.create({ quoteId: quote.id, clientOrderId, walletAddress: WALLETS[network]! });
    expect(replay.id).toBe(order.id);
    expect(replay.lastResponse.idempotentReplayed).toBe(true);

    await client.orders.submitPayment(clientOrderId, { reference: `FT ${run}` });
    const done = await client.sandbox.simulate(order.id, { action: "complete" });
    expect(done.status).toBe("completed");
    expect(done.payoutTxHash).toBeTruthy();
    expect((await client.orders.get(clientOrderId)).status).toBe("completed");
  });

  it("sells and is paid for the USDT that arrived", async () => {
    const rates = await client.rates.get();
    const network = rates.sellNetworks.find((n) => n !== "SOL");
    if (!network) return;
    const quote = await client.quotes.create({ side: "sell", amount: "60", network });
    const order = await client.orders.create({ quoteId: quote.id, clientOrderId: `${run}:sell` });
    expect(order.paymentInstructions.method).toBe("crypto_deposit");
    await client.orders.submitPayment(order.id, { txHash: txHashFor(network) });
    const done = await client.sandbox.simulate(order.id, { action: "complete", usdtReceived: "40" });
    expect(done.status).toBe("completed");
    expect(done.payout?.adjusted).toBe(true);
  });

  it("cancels, rejects, expires, and pages through the orders", async () => {
    const network = (await client.rates.get()).buyNetworks.find((n) => WALLETS[n])!;
    const place = async (suffix: string) => {
      const quote = await client.quotes.create({ side: "buy", amount: "50.00", network });
      return client.orders.create({ quoteId: quote.id, clientOrderId: `${run}:${suffix}`, walletAddress: WALLETS[network]! });
    };
    const a = await place("cancel");
    expect((await client.orders.cancel(a.id)).status).toBe("cancelled");
    const err = await client.orders.cancel(a.id).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(TwoPayApiError);
    expect(err).toMatchObject({ status: 409, code: "ORDER_NOT_CANCELLABLE" });

    const b = await place("reject");
    await client.orders.submitPayment(b.id, { reference: "FT reject" });
    expect((await client.sandbox.simulate(b.id, { action: "reject", reason: "Ödəyicinin adı uyğun gəlmir" })).rejectionReason).toBe("Ödəyicinin adı uyğun gəlmir");

    const c = await place("expire");
    expect((await client.sandbox.simulate(c.id, { action: "expire" })).status).toBe("expired");

    const mine: string[] = [];
    for await (const order of client.orders.listAll({ limit: 2 })) {
      if (order.clientOrderId.startsWith(run)) mine.push(order.clientOrderId);
      if (mine.length >= 3) break;
    }
    expect(mine).toEqual([`${run}:expire`, `${run}:reject`, `${run}:cancel`]);
  });

  it("is refused with a wrong secret", async () => {
    const wrong = new TwoPay({ apiKey, apiSecret: "tps_wrong", baseUrl });
    await expect(wrong.rates.get()).rejects.toMatchObject({ status: 401, code: "INVALID_SIGNATURE" });
  });

  it("reports the webhook test", async () => {
    const result = await client.webhooks.test();
    expect(typeof result.delivered).toBe("boolean");
  });
});
