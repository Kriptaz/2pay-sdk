# Changelog

## 1.1.0 (2026-12-17)

For 2Pay B2B API 1.9.0: stablecoins.

- `QuoteRequest.ForBuy(Asset, azn, network)` and `QuoteRequest.ForSell(Asset, amount, network)`,
  or `QuoteRequest.Asset` with `with { Asset = Asset.USDC }`; without one the quote is USDT, as before.
- `Quote.Asset` and `Order.Asset`; `Currency.USDC`.
- `Rates.Asset` (USDT, the top-level prices), `Rates.Assets` and `Rates.FindAsset(Asset)`: every
  stablecoin you can trade now (`AssetRates`). `SideRates.MinAmount`, the new name of `MinUsdt` (kept).
- `Asset` enum (`Unknown` for a coin this version does not know); `ErrorCode.UnsupportedAsset`.

## 1.0.1 (2026-12-16)

No code changes. The source now lives in the public repository
[Kriptaz/2pay-sdk](https://github.com/Kriptaz/2pay-sdk), where issues are welcome, and the package's links point there.
The package carries Source Link, so debuggers can step into the source, and the release workflow publishes a GitHub build provenance attestation for it.

## 1.0.0 (2026-12-15)

First release, for 2Pay B2B API 1.8.0.

- Every operation: rates, quotes, orders (create, get, list, `ListAllAsync` over every page,
  payment notice, cancel), account, webhook test, sandbox simulator, OpenAPI document.
- HMAC-SHA256 request signing with a fresh timestamp on every attempt, never the same
  timestamp twice per client, so identical requests sent in parallel get distinct signatures.
- Retries with backoff for reads and idempotent order creation; 429 and RATE_UNAVAILABLE
  for every call; per-attempt timeouts and `CancellationToken`.
- `TwoPayWebhooks.Verify` with constant-time comparison and a 5-minute timestamp window.
- Typed results (`decimal` amounts, `DateTimeOffset` times, nullable where the API may send
  null, enums that read new values as `Unknown`) and `TwoPayApiException` with the API's
  stable error codes.
- .NET 8+, no dependencies outside the framework.
