# Contributing

Thank you for helping. Issues and pull requests are welcome; for anything about your company's
API access, keys or orders, write to 2Pay through your account instead. Security problems go
through [SECURITY.md](SECURITY.md), never a public issue.

## Working on an SDK

| SDK | Needs | Check everything |
|---|---|---|
| `typescript/` | Node.js 22 or 24 | `npm ci --ignore-scripts && npm run typecheck && npm test && npm run build && npm run smoke` |
| `java/` | JDK 11 or newer, Maven | `mvn -B verify` |
| `dotnet/` | .NET 10 SDK (and the .NET 8 runtime) | `dotnet build -c Release && dotnet test -c Release --no-build` |

All three follow the same rules (see the README's "What every SDK does"): a change to one is
usually a change to all three, with the same tests. The signing vectors in `testdata/` and the
API's document in `openapi/` are shared; the copy in `openapi/` follows the live API
(`openapi-sync.yml`), so do not edit it by hand.

The end-to-end tests run against a sandbox only when `TWOPAY_SANDBOX_API_KEY` and
`TWOPAY_SANDBOX_API_SECRET` are set in your shell. Never write a key into a file of this
repository.

## Pull requests

- Keep each pull request to one change, with its tests, and a line in the SDK's CHANGELOG
  under the next version.
- CI must pass (the "CI result" check) and CodeQL must find nothing new.
- Dependencies stay minimal: the TypeScript and .NET SDKs have none at run time, the Java SDK
  has Jackson. A new one needs a good reason.

## When the API changes

`openapi-sync.yml` pushes the new document to the branch `openapi-sync` and opens an issue
with the link for its pull request. On that branch, update each
SDK's operations, types and enums, set its `API_VERSION` to the document's `info.version`,
raise the SDK's own version (`package.json` and `src/version.ts`, `pom.xml` and
`Version.java`, `TwoPay.Sdk.csproj` and `SdkInfo.cs`) and add a CHANGELOG entry.

## Releases

Maintainers only: after the version change is merged, run **Actions > Release** with the SDK
(or push its tag, such as `java-v1.0.1`) and approve the `release` environment when asked.
