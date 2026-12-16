# Changelog

## 1.1.0 (2026-12-17)

For 2Pay B2B API 1.9.0: stablecoins.

- `quotes.create` takes an optional `asset` (`"USDT"` or `"USDC"`; left out, USDT as before).
- `Quote` and `Order` have `asset`; `Currency` can be `"USDC"`.
- `Rates` has `asset` (`"USDT"`, the top-level prices) and `assets`, every stablecoin you can
  trade now (`AssetRates`); `SideRates` has `minAmount`, the new name of `minUsdt` (kept).
- `ASSETS`, `Asset`, `AssetRates`; error code `UNSUPPORTED_ASSET`.

## 1.0.2 (2026-12-16)

No code changes. The source now lives in the public repository
[Kriptaz/2pay-sdk](https://github.com/Kriptaz/2pay-sdk), where issues are welcome, and the package's links point there.
Published with npm provenance, which links the package to the workflow run and commit that built it.

## 1.0.1 (2026-12-15)

No code changes. The first version published from GitHub Actions through npm trusted
publishing, without a stored npm token.

## 1.0.0 (2026-12-15)

First release, for 2Pay B2B API 1.8.0.

- Every operation: rates, quotes, orders (create, get, list, list all pages, payment
  notice, cancel), account, webhook test, sandbox simulator, OpenAPI document.
- HMAC-SHA256 request signing with a fresh timestamp on every attempt, never the same
  timestamp twice per client, so identical requests sent in parallel get distinct signatures.
- Retries with backoff for reads and idempotent order creation; 429 and RATE_UNAVAILABLE
  for every call; timeouts and AbortSignal.
- `verifyWebhook` with constant-time comparison and a 5-minute timestamp window.
- Typed results and `TwoPayApiError` with the API's stable error codes.
- ES modules and CommonJS, Node.js 20+, no runtime dependencies.
