# Security

## Reporting a problem

Please report a security problem privately, never in a public issue or pull request:
**[Security > Report a vulnerability](https://github.com/Kriptaz/2pay-sdk/security/advisories/new)**
in this repository. Only the maintainers see the report.

Report problems in these SDKs (for example a way to make one sign a request it should not,
accept a webhook it should not, or send a key of one environment to the other), and also
problems you find in the 2Pay API itself while using them: we pass those to the API's team.

Please include the SDK, its version, what you did and what happened, and a request id
(`X-Request-Id`) if you have one. Never include a working API key, API secret or webhook
secret: if one was exposed, revoke it in your 2Pay account first.

We will confirm that we received the report, keep you informed while we fix it, and credit
you in the advisory if you wish. Please give us reasonable time to release a fix before you
talk about the problem in public.

## Supported versions

The newest version of each SDK receives security fixes. Upgrade to it when an advisory is
published:

| SDK | Package |
|---|---|
| TypeScript / Node.js | `@2pay/sdk` on npm |
| Java | `az.2pay:twopay-sdk` on Maven Central |
| .NET | `TwoPay.Sdk` on NuGet |

## How releases are protected

- The main branch changes only through pull requests whose checks pass (tests of all three
  SDKs, CodeQL); history cannot be rewritten, and release tags cannot be moved or deleted.
- Releases are built and published only by `.github/workflows/release.yml`, in the `release`
  environment, after a maintainer approves the run. npm and NuGet accept them through trusted
  publishing (short-lived OIDC credentials, no stored registry keys) and take only a staged
  version, which a maintainer approves on npmjs.com or nuget.org with two-factor
  authentication; Maven Central files are
  signed with the 2Pay SDK key (fingerprint `E243 7245 C0F4 04FD BF3B  D4A9 5375 E641 24A6 A5EE`).
- Every published file has a build provenance attestation:
  `gh attestation verify <file> --repo Kriptaz/2pay-sdk`. npm packages also carry npm
  provenance (`npm audit signatures`).
- Workflows use the least permissions they need and pin every action to a commit.
- Dependabot, secret scanning with push protection, CodeQL and OpenSSF Scorecard watch the
  repository; the signing and webhook code is also tested with generated input (fast-check).
