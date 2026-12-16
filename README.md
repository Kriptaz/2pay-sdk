# 2Pay SDKs

[![CI](https://github.com/Kriptaz/2pay-sdk/actions/workflows/ci.yml/badge.svg)](https://github.com/Kriptaz/2pay-sdk/actions/workflows/ci.yml)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/Kriptaz/2pay-sdk/badge)](https://scorecard.dev/viewer/?uri=github.com/Kriptaz/2pay-sdk)

Official client libraries for the [2Pay](https://2pay.az) B2B API, with which banks, fintechs
and payment companies buy and sell stablecoins (USDT, USDC) for Azerbaijani manat (AZN) from their own systems.

| Language | Package | Needs | Folder |
|---|---|---|---|
| TypeScript / Node.js | [`@2pay/sdk`](https://www.npmjs.com/package/@2pay/sdk) on npm | Node.js 20+, no dependencies | [`typescript/`](typescript/README.md) |
| Java | [`az.2pay:twopay-sdk`](https://central.sonatype.com/artifact/az.2pay/twopay-sdk) on Maven Central | Java 11+, Jackson | [`java/`](java/README.md) |
| .NET | [`TwoPay.Sdk`](https://www.nuget.org/packages/TwoPay.Sdk) on NuGet | .NET 8+, no dependencies | [`dotnet/`](dotnet/README.md) |

```sh
npm install @2pay/sdk
dotnet add package TwoPay.Sdk
```

```xml
<dependency>
  <groupId>az.2pay</groupId>
  <artifactId>twopay-sdk</artifactId>
  <version>1.1.0</version>
</dependency>
```

Each folder's README shows how to use it. The API itself is described at
[app.2pay.az/docs](https://app.2pay.az/docs#sdks) and in its OpenAPI document,
[api.2pay.az/v1/openapi.yaml](https://api.2pay.az/v1/openapi.yaml) (a copy is in
[`openapi/`](openapi/openapi.yaml)). Access to the API follows a company check and an
agreement: apply at [app.2pay.az/business](https://app.2pay.az/business#apply). The
sandbox, `https://api-sandbox.2pay.az/v1`, uses test keys and moves no real money.

## What every SDK does, the same way

- **Signs every request.** `X-Api-Key`, `X-Timestamp` (Unix milliseconds) and `X-Signature` =
  hex(HMAC-SHA256(secret, `"<timestamp>\n<METHOD>\n<path?query as sent>\n<hex sha256(body)>"`)),
  signed again on every attempt because the API accepts each signature once. A client never
  signs with the same timestamp twice, so identical requests sent in parallel do not collide.
- **Picks the environment from the key.** `tp_test_` connects to the sandbox, `tp_live_` to the
  live API; a key of one environment is never sent to the other.
- **Retries only what is safe.** Reads and order creation (idempotent on `clientOrderId`) are
  retried after a connection failure, a timeout and 500/502/503/504; every call after 429 and
  `503 RATE_UNAVAILABLE`. A payment notice, cancel, quote or simulate whose answer was lost
  is not sent again.
- **One error type.** The API's `{"error": {"code", "message"}}` becomes an error with the HTTP
  status, the stable code (such as `QUOTE_EXPIRED`), the message and `X-Request-Id`.
- **Verifies webhooks.** `X-2Pay-Signature` = hex(HMAC-SHA256(webhook secret,
  `"<X-2Pay-Timestamp>.<raw body>"`)), compared in constant time, timestamp within 5 minutes.

Keep the API secret and the webhook secret on your server only: never in a browser, a mobile
app or a repository.

## Verifying a package

Every release is built and published by [`release.yml`](.github/workflows/release.yml) in
this repository, from main or a release tag, after its tests pass and a maintainer approves
the `release` environment. No one publishes from a laptop.

- **npm:** staged by the workflow with [provenance](https://docs.npmjs.com/generating-provenance-statements)
  and installable only after a maintainer approves it on npmjs.com with two-factor
  authentication ([staged publishing](https://docs.npmjs.com/staged-publishing)).
  `npm audit signatures` checks it, and the package page links to the commit and the run.
- **Maven Central:** every file is signed with the 2Pay SDK key, fingerprint
  `E243 7245 C0F4 04FD BF3B  D4A9 5375 E641 24A6 A5EE` (on keyserver.ubuntu.com).
- **NuGet:** staged through trusted publishing and restorable only after a maintainer
  promotes it on nuget.org ([staged publishing](https://devblogs.microsoft.com/dotnet/nuget-staged-publishing/));
  the package has Source Link to this repository's commit.
- **All three:** the files the workflow built carry a GitHub build provenance attestation:
  `gh attestation verify <file> --repo Kriptaz/2pay-sdk`.

## Tests that tie the SDKs to the API

- [`testdata/signing-vectors.json`](testdata/signing-vectors.json): request and webhook
  signatures every SDK must produce; 2Pay's API checks the same vectors against its own
  signing, so an SDK that passes them signs the way the API verifies. The secrets in it are
  made up for the tests.
- Each SDK's contract tests compare its operations, enums and types with
  `openapi/openapi.yaml` and check that it names the API's current version.
- Each SDK's client tests run against an in-process API that checks signatures like 2Pay's
  gateway (headers, key environment, 5-minute window, HMAC, each signature once).
- Property-based tests ([`typescript/test/properties.test.ts`](typescript/test/properties.test.ts),
  with fast-check) feed the signing and webhook code thousands of generated secrets, paths,
  bodies, headers and byte strings: a body signed as text or as bytes gives one signature,
  any change to a signed field or body changes it, a tampered or late webhook is refused,
  and arbitrary input is only ever refused with a `TwoPayWebhookError`.
- Each SDK has an end-to-end test against a real sandbox, skipped unless
  `TWOPAY_SANDBOX_API_KEY` and `TWOPAY_SANDBOX_API_SECRET` are set
  (`TWOPAY_SANDBOX_BASE_URL` points it at another stack).
- [`openapi-sync.yml`](.github/workflows/openapi-sync.yml) compares the copy with the live
  document every day. When the API has changed, it pushes the new document to the branch
  `openapi-sync`, runs CI there, so the contract tests show what each SDK must follow, and
  opens an issue with the link for the pull request.

## Releasing

Raise the SDK's version (and its `SDK_VERSION` constant) and add a CHANGELOG entry in a pull
request. After it is merged, a maintainer runs **Actions > Release > Run workflow** with the
SDK, or pushes its tag (`typescript-v<version>`, `java-v<version>`, `dotnet-v<version>`); the
version must equal the SDK's own, and each version is published once. The run waits for a
reviewer of the `release` environment, then tests, builds, attests and publishes (npm and
NuGet: stages, and a maintainer approves the staged version on npmjs.com or nuget.org). See
[CONTRIBUTING.md](CONTRIBUTING.md) for the rest.

## Security

Please do not open a public issue for a security problem: see [SECURITY.md](SECURITY.md).

## License

[MIT](LICENSE)
