# Changelog

## 1.1.0 (2026-12-17)

For 2Pay B2B API 1.9.0: stablecoins.

- `QuoteRequest.buy(Asset, azn, network)` and `QuoteRequest.sell(Asset, amount, network)` (and
  a constructor with `Asset`); without one the quote is USDT, as before.
- `Quote.getAsset()` and `Order.getAsset()`; `Currency.USDC`.
- `Rates.getAsset()` (USDT, the top-level prices), `Rates.getAssets()` and
  `Rates.findAsset(Asset)`: every stablecoin you can trade now (`AssetRates`).
  `SideRates.getMinAmount()`, the new name of `getMinUsdt()` (kept).
- `Asset` enum (`UNKNOWN` for a coin this version does not know); `ErrorCode.UNSUPPORTED_ASSET`.

## 1.0.1 (2026-12-16)

No code changes. The source now lives in the public repository
[Kriptaz/2pay-sdk](https://github.com/Kriptaz/2pay-sdk), where issues are welcome, and the package's links point there.
The release workflow also publishes a GitHub build provenance attestation for the jar.

## 1.0.0 (2026-12-15)

First release, for 2Pay B2B API 1.8.0.

- Every operation: rates, quotes, orders (create, get, list, iterate every page, payment
  notice, cancel), account, webhook test, sandbox simulator, OpenAPI document.
- HMAC-SHA256 request signing with a fresh timestamp on every attempt, never the same
  timestamp twice per client, so identical requests sent in parallel get distinct signatures.
- Retries with backoff for reads and idempotent order creation; 429 and RATE_UNAVAILABLE
  for every call; per-call timeouts.
- `Webhooks.verify` with constant-time comparison and a 5-minute timestamp window.
- Typed results (`BigDecimal` amounts, `Instant` times, enums that tolerate new values) and
  `TwoPayApiException` with the API's stable error codes.
- Java 11+, `java.net.http`, one dependency (Jackson databind).
