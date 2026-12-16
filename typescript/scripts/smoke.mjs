// Installs the packed package into an empty project and uses it the ways partners will:
// require() and import from JavaScript, and TypeScript under both module systems.
import { execFileSync } from "node:child_process";
import { mkdtempSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { createRequire } from "node:module";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const tsc = createRequire(import.meta.url).resolve("typescript/bin/tsc");
const dir = mkdtempSync(join(tmpdir(), "2pay-sdk-smoke-"));
const run = (cmd, args, cwd = dir) => execFileSync(cmd, args, { cwd, stdio: "inherit" });
try {
  run("npm", ["pack", "--pack-destination", dir], root);
  const tarball = readdirSync(dir).find((f) => f.endsWith(".tgz"));
  writeFileSync(join(dir, "package.json"), JSON.stringify({ name: "smoke", private: true }));
  run("npm", ["install", "--no-audit", "--no-fund", "--ignore-scripts", `./${tarball}`, "@types/node@22"]);

  writeFileSync(join(dir, "cjs.cjs"), `
const { TwoPay, verifyWebhook, TwoPayApiError, ERROR_CODES } = require("@2pay/sdk");
const c = new TwoPay({ apiKey: "tp_test_x", apiSecret: "s" });
if (c.environment !== "sandbox" || typeof verifyWebhook !== "function" || !ERROR_CODES.includes("QUOTE_EXPIRED") || !(new TwoPayApiError({ status: 409, code: "X", message: "m", requestId: null, environment: null }) instanceof Error)) process.exit(1);
console.log("require ok");
`);
  writeFileSync(join(dir, "esm.mjs"), `
import { TwoPay, API_VERSION } from "@2pay/sdk";
const c = new TwoPay({ apiKey: "tp_live_x", apiSecret: "s" });
if (c.baseUrl !== "https://api.2pay.az" || !API_VERSION) process.exit(1);
console.log("import ok");
`);
  run(process.execPath, ["cjs.cjs"]);
  run(process.execPath, ["esm.mjs"]);

  const source = `
import { TwoPay, TwoPayApiError, type Order, type WithResponse } from "@2pay/sdk";
export async function place(c: TwoPay): Promise<WithResponse<Order>> {
  const q = await c.quotes.create({ side: "buy", amount: "100.00", network: "TRC20" });
  try {
    return await c.orders.create({ quoteId: q.id, clientOrderId: "x", walletAddress: "T" });
  } catch (e) {
    if (e instanceof TwoPayApiError && e.code === "QUOTE_EXPIRED") throw e;
    throw e;
  }
}
`;
  writeFileSync(join(dir, "use.mts"), source);
  writeFileSync(join(dir, "use.cts"), source);
  for (const [module, resolution] of [["nodenext", "nodenext"], ["commonjs", "node10"], ["esnext", "bundler"]]) {
    run(process.execPath, [tsc, "--noEmit", "--strict", "--skipLibCheck", "false", "--types", "node", "--module", module, "--moduleResolution", resolution, "--target", "es2022", ...(module === "nodenext" ? ["use.mts", "use.cts"] : ["use.mts"])]);
    console.log(`types ok (${module}/${resolution})`);
  }
} finally {
  rmSync(dir, { recursive: true, force: true });
}
