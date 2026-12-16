using System.Collections.Concurrent;
using System.Globalization;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Hosting.Server;
using Microsoft.AspNetCore.Hosting.Server.Features;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Http.Features;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Logging;

namespace TwoPay.Sdk.Tests;

/// <summary>Files of the repository the tests read.</summary>
internal static class Repo
{
    public static string Root { get; } = FindRoot();

    public static string OpenApiPath => Path.Combine(Root, "openapi", "openapi.yaml");

    public static string VectorsPath => Path.Combine(Root, "testdata", "signing-vectors.json");

    private static string FindRoot()
    {
        for (var dir = new DirectoryInfo(AppContext.BaseDirectory); dir is not null; dir = dir.Parent)
        {
            if (File.Exists(Path.Combine(dir.FullName, "openapi", "openapi.yaml"))) return dir.FullName;
        }
        throw new InvalidOperationException("The repository root (with openapi/openapi.yaml) was not found");
    }
}

/// <summary>Starts Kestrel on a free local port.</summary>
internal static class LocalServer
{
    public static async Task<(WebApplication App, string Url)> StartAsync(RequestDelegate handler)
    {
        var builder = WebApplication.CreateSlimBuilder();
        builder.Logging.ClearProviders();
        builder.WebHost.UseUrls("http://127.0.0.1:0");
        var app = builder.Build();
        app.Run(handler);
        await app.StartAsync();
        var url = app.Services.GetRequiredService<IServer>().Features.Get<IServerAddressesFeature>()!.Addresses.First();
        return (app, url.TrimEnd('/'));
    }
}

/// <summary>
/// An in-process stand-in for the 2Pay B2B API that checks every signature the way the gateway and
/// the partners service do (the 2Pay API's gateway and partners service): the three
/// headers, the key's environment, a timestamp within 5 minutes, HMAC-SHA256 over
/// "&lt;timestamp&gt;\n&lt;METHOD&gt;\n&lt;path?query as sent&gt;\n&lt;sha256(body)&gt;", and each
/// signature once. Behind it, a small model of quotes, orders, idempotency, payment notices,
/// cancels, paging and the sandbox simulator, with the API's status codes and error codes. The same
/// model as the TypeScript SDK's test/mockApi.ts.
/// </summary>
internal sealed class MockApi : IAsyncDisposable
{
    private static readonly string[] Networks = { "TRC20", "BEP20", "SOL", "ARBITRUM", "AVAXC", "TON", "ERC20", "MANTLE" };

    // USDC is not on TRC20, TON or MANTLE.
    private static readonly string[] UsdcNetworks = { "BEP20", "SOL", "ARBITRUM", "AVAXC", "ERC20" };

    private static string[] NetworksOf(string asset) => asset == "USDC" ? UsdcNetworks : Networks;
    private const long WindowMs = 5 * 60 * 1000;

    public sealed record Recorded(string Method, string Url, IReadOnlyDictionary<string, string> Headers, string Body)
    {
        public string? Header(string name) => Headers.TryGetValue(name.ToLowerInvariant(), out var v) ? v : null;
    }

    public sealed class Fault
    {
        public string? Match { get; init; }
        public int Status { get; init; }
        public string? Code { get; init; }
        public string? RawBody { get; init; }
        public Dictionary<string, string> Headers { get; init; } = new();
        /// <summary>"before": close without handling; "after": handle, then close without an answer.</summary>
        public string? Drop { get; init; }
        public int DelayMs { get; init; }
        public int Times { get; set; } = 1;
    }

    private sealed class HttpError(int status, string code, string message) : Exception(message)
    {
        public int Status { get; } = status;
        public string Code { get; } = code;
    }

    private sealed record Answer(int Status, JsonNode Body, Dictionary<string, string>? Headers = null);

    public ConcurrentQueue<Recorded> RequestLog { get; } = new();
    public List<Fault> Faults { get; } = new();
    public int Handled;
    public string Environment { get; }
    public string ApiKey { get; }
    public string ApiSecret { get; } = "tps_mocksecret";
    public string? WebhookUrl { get; set; }
    public string WebhookSecret { get; set; } = "whsec_mock";
    public string Url { get; private set; } = "";

    private WebApplication? _app;
    private readonly HashSet<string> _nonces = new();
    private readonly Dictionary<string, JsonObject> _quotes = new();
    private readonly List<JsonObject> _orders = new();
    private readonly Dictionary<string, (string QuoteId, string OrderId)> _byClientId = new();
    private int _seq;
    private readonly object _lock = new();

    private MockApi(string environment)
    {
        Environment = environment;
        ApiKey = environment == "sandbox" ? "tp_test_mock0001" : "tp_live_mock0001";
    }

    public static async Task<MockApi> StartAsync(string environment = "sandbox")
    {
        var api = new MockApi(environment);
        (api._app, api.Url) = await LocalServer.StartAsync(api.HandleAsync);
        return api;
    }

    public List<Recorded> Requests => RequestLog.ToList();

    public Recorded Last => Requests[^1];

    public int OrderCount
    {
        get { lock (_lock) return _orders.Count; }
    }

    public void AddFault(Fault fault)
    {
        lock (Faults) Faults.Add(fault);
    }

    public async ValueTask DisposeAsync()
    {
        if (_app is not null) await _app.DisposeAsync();
    }

    private async Task HandleAsync(HttpContext ctx)
    {
        using var buffer = new MemoryStream();
        await ctx.Request.Body.CopyToAsync(buffer);
        var raw = buffer.ToArray();
        var url = ctx.Features.Get<IHttpRequestFeature>()!.RawTarget;
        var method = ctx.Request.Method;
        var headers = ctx.Request.Headers.ToDictionary(h => h.Key.ToLowerInvariant(), h => h.Value.ToString());
        RequestLog.Enqueue(new Recorded(method, url, headers, Encoding.UTF8.GetString(raw)));

        var pathOnly = url.Split('?')[0];
        Fault? fault = null;
        lock (Faults)
        {
            fault = Faults.FirstOrDefault(f => f.Times > 0 && (f.Match is null || $"{method} {pathOnly}".StartsWith(f.Match, StringComparison.Ordinal)));
            if (fault is not null) fault.Times--;
        }
        if (fault is { DelayMs: > 0 })
        {
            try
            {
                await Task.Delay(fault.DelayMs, ctx.RequestAborted);
            }
            catch (OperationCanceledException)
            {
                return;
            }
        }
        if (fault?.Drop == "before")
        {
            ctx.Abort();
            return;
        }

        ctx.Response.Headers["X-Request-Id"] = "req_" + Interlocked.Increment(ref _seq);
        ctx.Response.Headers["X-2Pay-Environment"] = Environment;
        if (fault is not null && fault.Drop is null)
        {
            foreach (var (k, v) in fault.Headers) ctx.Response.Headers[k] = v;
            if (fault.RawBody is not null)
            {
                ctx.Response.StatusCode = fault.Status == 0 ? 502 : fault.Status;
                ctx.Response.ContentType = "text/html";
                await ctx.Response.WriteAsync(fault.RawBody);
            }
            else
            {
                await SendAsync(ctx, fault.Status == 0 ? 500 : fault.Status, Error(fault.Code ?? "INTERNAL_ERROR", "Injected failure"));
            }
            return;
        }

        try
        {
            if (method == "GET" && pathOnly == "/v1/openapi.yaml")
            {
                ctx.Response.ContentType = "application/yaml; charset=utf-8";
                await ctx.Response.Body.WriteAsync(await File.ReadAllBytesAsync(Repo.OpenApiPath));
                return;
            }
            ctx.Response.Headers.CacheControl = "no-store";
            Verify(method, url, headers, raw);
            Interlocked.Increment(ref Handled);
            Answer answer;
            lock (_lock) answer = Route(method, url, Encoding.UTF8.GetString(raw));
            if (fault?.Drop == "after")
            {
                ctx.Abort();
                return;
            }
            foreach (var (k, v) in answer.Headers ?? new()) ctx.Response.Headers[k] = v;
            await SendAsync(ctx, answer.Status, answer.Body);
        }
        catch (HttpError e)
        {
            await SendAsync(ctx, e.Status, Error(e.Code, e.Message));
        }
    }

    private static JsonObject Error(string code, string message) =>
        new() { ["error"] = new JsonObject { ["code"] = code, ["message"] = message } };

    private static async Task SendAsync(HttpContext ctx, int status, JsonNode body)
    {
        ctx.Response.StatusCode = status;
        ctx.Response.ContentType = "application/json";
        await ctx.Response.WriteAsync(body.ToJsonString());
    }

    private void Verify(string method, string url, Dictionary<string, string> headers, byte[] body)
    {
        headers.TryGetValue("x-api-key", out var key);
        headers.TryGetValue("x-timestamp", out var ts);
        headers.TryGetValue("x-signature", out var sig);
        if (string.IsNullOrEmpty(key) || string.IsNullOrEmpty(ts) || string.IsNullOrEmpty(sig))
        {
            throw new HttpError(401, "UNAUTHENTICATED", "Sign the request with the X-Api-Key, X-Timestamp and X-Signature headers");
        }
        if (!Regex.IsMatch(ts, "^-?\\d+$")) throw new HttpError(401, "INVALID_SIGNATURE", "X-Timestamp must be unix time in milliseconds");
        if (Environment == "live" && key.StartsWith("tp_test_", StringComparison.Ordinal))
        {
            throw new HttpError(401, "INVALID_SIGNATURE", "This is a sandbox key: send it to https://api-sandbox.2pay.az");
        }
        if (Environment == "sandbox" && key.StartsWith("tp_live_", StringComparison.Ordinal))
        {
            throw new HttpError(401, "INVALID_SIGNATURE", "This is a live key: send it to https://api.2pay.az");
        }
        if (key != ApiKey || sig.Length != 64) throw new HttpError(401, "INVALID_SIGNATURE", "Invalid API key or signature");
        if (Math.Abs(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - long.Parse(ts, CultureInfo.InvariantCulture)) > WindowMs)
        {
            throw new HttpError(401, "INVALID_SIGNATURE", "Request timestamp is outside the allowed 5 minute window");
        }
        // Computed here apart from TwoPaySigning: HMAC over the canonical string.
        var canonical = $"{ts}\n{method.ToUpperInvariant()}\n{url}\n{Convert.ToHexString(SHA256.HashData(body)).ToLowerInvariant()}";
        var expected = Convert.ToHexString(HMACSHA256.HashData(Encoding.UTF8.GetBytes(ApiSecret), Encoding.UTF8.GetBytes(canonical))).ToLowerInvariant();
        var given = sig.ToLowerInvariant();
        if (expected != given) throw new HttpError(401, "INVALID_SIGNATURE", "Invalid API key or signature");
        lock (_nonces)
        {
            if (!_nonces.Add(given))
            {
                throw new HttpError(401, "INVALID_SIGNATURE", "This request was already used; sign every request, including retries, with a fresh timestamp");
            }
        }
    }

    private Answer Route(string method, string url, string raw)
    {
        var parts = url.Split('?', 2);
        var path = parts[0];
        var query = parts.Length > 1 ? parts[1] : "";
        Match m;
        if (method == "GET" && path == "/v1/rates") return new(200, Rates());
        if (method == "POST" && path == "/v1/quotes") return new(201, CreateQuote(Body(raw)));
        if (method == "POST" && path == "/v1/orders") return CreateOrder(Body(raw));
        if (method == "GET" && path == "/v1/orders") return new(200, List(Query(query)));
        if (method == "GET" && path == "/v1/account") return new(200, Account());
        if (method == "POST" && path == "/v1/webhooks/test") return new(200, Ping());
        if ((m = Regex.Match(path, "^/v1/orders/([^/]+)$")).Success && method == "GET") return new(200, Find(m.Groups[1].Value));
        if ((m = Regex.Match(path, "^/v1/orders/([^/]+)/payment$")).Success && method == "POST") return new(200, Payment(m.Groups[1].Value, Body(raw)));
        if ((m = Regex.Match(path, "^/v1/orders/([^/]+)/cancel$")).Success && method == "POST") return new(200, Cancel(m.Groups[1].Value));
        if ((m = Regex.Match(path, "^/v1/sandbox/orders/([^/]+)/simulate$")).Success && method == "POST" && Environment == "sandbox")
        {
            return new(200, Simulate(m.Groups[1].Value, Body(raw)));
        }
        throw new HttpError(404, "NOT_FOUND", "Not found");
    }

    private static JsonObject Body(string raw)
    {
        if (raw.Length == 0) return new JsonObject();
        try
        {
            return JsonNode.Parse(raw) as JsonObject ?? throw new HttpError(400, "VALIDATION_ERROR", "body: malformed JSON");
        }
        catch (JsonException)
        {
            throw new HttpError(400, "VALIDATION_ERROR", "body: malformed JSON");
        }
    }

    private static Dictionary<string, string> Query(string raw)
    {
        var q = new Dictionary<string, string>();
        foreach (var pair in raw.Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            var kv = pair.Split('=', 2);
            q[kv[0]] = kv.Length > 1 ? Uri.UnescapeDataString(kv[1]) : "";
        }
        return q;
    }

    private static string? Text(JsonObject node, string field) =>
        node[field] is JsonValue v && v.TryGetValue<string>(out var s) ? s : null;

    private JsonObject CreateQuote(JsonObject input)
    {
        var side = Text(input, "side");
        var amount = Text(input, "amount");
        var network = Text(input, "network");
        var asset = input.ContainsKey("asset") ? Text(input, "asset") : "USDT";
        if (side is not ("buy" or "sell")) throw new HttpError(400, "VALIDATION_ERROR", "side: buy or sell");
        if (asset is not ("USDT" or "USDC")) throw new HttpError(422, "UNSUPPORTED_ASSET", "asset: unsupported stablecoin (USDT or USDC)");
        var pattern = side == "buy" ? "^\\d{1,12}(\\.\\d{1,2})?$" : "^\\d{1,12}(\\.\\d{1,6})?$";
        if (amount is null || !Regex.IsMatch(amount, pattern)) throw new HttpError(400, "VALIDATION_ERROR", "amount: malformed");
        if (network is null || !NetworksOf(asset).Contains(network)) throw new HttpError(422, "UNSUPPORTED_NETWORK", "Unsupported network");
        var q = new JsonObject
        {
            ["id"] = Guid.NewGuid().ToString(),
            ["side"] = side,
            ["asset"] = asset,
            ["network"] = network,
            ["amount"] = amount,
            ["expiresAt"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() + WindowMs,
            ["used"] = false,
        };
        _quotes[(string)q["id"]!] = q;
        return QuoteBody(q);
    }

    private Answer CreateOrder(JsonObject input)
    {
        var quoteId = Text(input, "quoteId");
        var clientOrderId = Text(input, "clientOrderId");
        var wallet = input["walletAddress"];
        if (quoteId is null || !Regex.IsMatch(quoteId, "^[0-9a-f-]{36}$")) throw new HttpError(400, "VALIDATION_ERROR", "quoteId: a UUID");
        if (clientOrderId is null || !Regex.IsMatch(clientOrderId, "^[A-Za-z0-9._:-]{1,64}$"))
        {
            throw new HttpError(400, "VALIDATION_ERROR", "clientOrderId: 1-64 of A-Z a-z 0-9 . _ : -");
        }
        if (_byClientId.TryGetValue(clientOrderId, out var previous))
        {
            if (previous.QuoteId != quoteId) throw new HttpError(409, "IDEMPOTENCY_CONFLICT", "clientOrderId was used with another quote");
            return new(200, Find(previous.OrderId), new() { ["Idempotent-Replayed"] = "true" });
        }
        if (!_quotes.TryGetValue(quoteId, out var q)) throw new HttpError(404, "QUOTE_NOT_FOUND", "Quote not found");
        if ((bool)q["used"]!) throw new HttpError(409, "QUOTE_ALREADY_USED", "The quote already has an order");
        if ((long)q["expiresAt"]! < DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()) throw new HttpError(409, "QUOTE_EXPIRED", "The quote has expired. Request a new one.");
        var buy = (string)q["side"]! == "buy";
        if (buy && wallet is not JsonValue) throw new HttpError(400, "VALIDATION_ERROR", "walletAddress: required for a buy");
        if (!buy && wallet is not null) throw new HttpError(400, "VALIDATION_ERROR", "walletAddress: not allowed for a sell");
        q["used"] = true;
        var now = DateTimeOffset.UtcNow.ToString("O", CultureInfo.InvariantCulture);
        var quote = QuoteBody(q);
        var instructions = buy
            ? new JsonObject { ["method"] = "bank_transfer", ["amount"] = quote["send"]!.DeepClone(), ["bankAccount"] = "AZ00 SBOX 0000 0000 0000 0000 0000", ["reference"] = "2P-REF" }
            : new JsonObject { ["method"] = "crypto_deposit", ["amount"] = quote["send"]!.DeepClone(), ["network"] = (string)q["network"]!, ["address"] = "TSandboxDepositAddressxxxxxxxxxxxx" };
        var order = new JsonObject
        {
            ["id"] = Guid.NewGuid().ToString(),
            ["reference"] = $"2P-{_orders.Count + 1:D8}",
            ["clientOrderId"] = clientOrderId,
            ["side"] = (string)q["side"]!,
            ["status"] = "pending_payment",
            ["asset"] = (string)q["asset"]!,
            ["network"] = (string)q["network"]!,
            ["walletAddress"] = buy ? wallet!.DeepClone() : null,
            ["send"] = quote["send"]!.DeepClone(),
            ["receive"] = quote["receive"]!.DeepClone(),
            ["rate"] = quote["rate"]!.DeepClone(),
            ["fees"] = quote["fees"]!.DeepClone(),
            ["paymentInstructions"] = instructions,
            ["paymentReference"] = null,
            ["depositTxHash"] = null,
            ["payoutTxHash"] = null,
            ["payout"] = null,
            ["rejectionReason"] = null,
            ["paymentDeadline"] = DateTimeOffset.UtcNow.AddHours(2).ToString("O", CultureInfo.InvariantCulture),
            ["createdAt"] = now,
            ["updatedAt"] = now,
        };
        _orders.Insert(0, order);
        _byClientId[clientOrderId] = (quoteId, (string)order["id"]!);
        return new(201, order);
    }

    private JsonObject Find(string id) =>
        _orders.FirstOrDefault(o => (string)o["id"]! == id || (string)o["clientOrderId"]! == id)
        ?? throw new HttpError(404, "ORDER_NOT_FOUND", "Order not found");

    private JsonObject List(Dictionary<string, string> query)
    {
        query.TryGetValue("status", out var status);
        if (!int.TryParse(query.GetValueOrDefault("limit", "50"), NumberStyles.None, CultureInfo.InvariantCulture, out var limit) || limit < 1 || limit > 100)
        {
            throw new HttpError(400, "VALIDATION_ERROR", "limit: 1-100");
        }
        var offset = 0;
        if (query.TryGetValue("cursor", out var cursor) && cursor.Length > 0)
        {
            // Base64 with padding, so it must travel percent-encoded and be signed as sent.
            string decoded;
            try
            {
                decoded = Encoding.UTF8.GetString(Convert.FromBase64String(cursor));
            }
            catch (FormatException)
            {
                decoded = "";
            }
            var m = Regex.Match(decoded, "^offset:(\\d+)$");
            if (!m.Success) throw new HttpError(400, "VALIDATION_ERROR", "cursor: invalid");
            offset = int.Parse(m.Groups[1].Value, CultureInfo.InvariantCulture);
        }
        var all = _orders.Where(o => status is null || (string)o["status"]! == status).ToList();
        var data = new JsonArray(all.Skip(offset).Take(limit).Select(o => (JsonNode)o.DeepClone()).ToArray());
        var next = offset + limit < all.Count ? Convert.ToBase64String(Encoding.UTF8.GetBytes($"offset:{offset + limit}")) : null;
        return new JsonObject { ["data"] = data, ["nextCursor"] = next };
    }

    private JsonObject Payment(string id, JsonObject input)
    {
        var order = Find(id);
        if ((string)order["status"]! != "pending_payment")
        {
            throw new HttpError(409, "ORDER_NOT_AWAITING_PAYMENT", "Payment was already reported, or the order is closed");
        }
        if ((string)order["side"]! == "buy")
        {
            var reference = Text(input, "reference");
            if (reference is null || reference.Trim().Length < 3) throw new HttpError(400, "VALIDATION_ERROR", "reference: required");
            order["paymentReference"] = reference.Trim();
        }
        else
        {
            var tx = Text(input, "txHash");
            if (tx is null || !Regex.IsMatch(tx, "^[0-9a-f]{64}$")) throw new HttpError(400, "VALIDATION_ERROR", "txHash: malformed");
            if (_orders.Any(o => o["depositTxHash"] is JsonValue v && (string?)v == tx)) throw new HttpError(409, "TX_ALREADY_USED", "The transaction hash was already reported");
            order["depositTxHash"] = tx;
        }
        order["status"] = "payment_submitted";
        order["updatedAt"] = DateTimeOffset.UtcNow.ToString("O", CultureInfo.InvariantCulture);
        return order;
    }

    private JsonObject Cancel(string id)
    {
        var order = Find(id);
        if ((string)order["status"]! != "pending_payment") throw new HttpError(409, "ORDER_NOT_CANCELLABLE", "Only pending_payment orders can be cancelled");
        order["status"] = "cancelled";
        order["updatedAt"] = DateTimeOffset.UtcNow.ToString("O", CultureInfo.InvariantCulture);
        return order;
    }

    private JsonObject Simulate(string id, JsonObject input)
    {
        var order = Find(id);
        var action = Text(input, "action");
        if (action is not ("complete" or "reject" or "expire" or "pause_deposit" or "resume_deposit")) throw new HttpError(400, "VALIDATION_ERROR", "action: unknown");
        var status = (string)order["status"]!;
        if (action is "complete" or "reject")
        {
            if (status != "payment_submitted") throw new HttpError(409, "ORDER_NOT_REVIEWABLE", "The order is not payment_submitted");
            if (action == "reject")
            {
                order["status"] = "rejected";
                order["rejectionReason"] = Text(input, "reason") ?? "Rejected by the 2Pay sandbox simulator";
            }
            else
            {
                order["status"] = "completed";
                if ((string)order["side"]! == "buy")
                {
                    order["payoutTxHash"] = new string('f', 64);
                }
                else
                {
                    var sent = decimal.Parse((string)order["send"]!["amount"]!, CultureInfo.InvariantCulture);
                    var given = Text(input, "usdtReceived");
                    var received = given is null ? sent : decimal.Parse(given, CultureInfo.InvariantCulture);
                    var adjusted = received < sent;
                    order["payout"] = new JsonObject
                    {
                        ["amount"] = adjusted
                            ? new JsonObject { ["amount"] = Math.Round(received * 1.6m, 2).ToString("F2", CultureInfo.InvariantCulture), ["currency"] = "AZN" }
                            : order["receive"]!.DeepClone(),
                        ["usdt"] = new JsonObject { ["amount"] = received.ToString("F6", CultureInfo.InvariantCulture), ["currency"] = (string)order["asset"]! },
                        ["adjusted"] = adjusted,
                    };
                }
            }
        }
        else if (action == "expire")
        {
            if (status != "pending_payment") throw new HttpError(409, "ORDER_NOT_AWAITING_PAYMENT", "The order is not pending_payment");
            order["status"] = "expired";
        }
        else
        {
            if ((string)order["side"]! != "sell") throw new HttpError(400, "VALIDATION_ERROR", "action: pause_deposit and resume_deposit take a sell order");
            var instructions = (JsonObject)order["paymentInstructions"]!;
            if (action == "pause_deposit") instructions["paused"] = true;
            else instructions.Remove("paused");
        }
        order["updatedAt"] = DateTimeOffset.UtcNow.ToString("O", CultureInfo.InvariantCulture);
        return order;
    }

    private JsonObject Account() => new()
    {
        ["id"] = "6f1d1c3e-1b8e-4a49-9d4c-2f1e0b9a7c55",
        ["name"] = "Mock Bank",
        ["status"] = "active",
        ["payoutAccount"] = "AZ21NABZ00000000137010001944",
        ["maxOrderAzn"] = "100000.00",
        ["dailyLimitAzn"] = "500000.00",
        ["webhookUrl"] = WebhookUrl,
        ["createdAt"] = "2026-12-01T10:00:00.000Z",
        ["kind"] = "bank",
        ["taxId"] = "1234567891",
        ["contactEmail"] = "api@example.com",
        ["keys"] = new JsonArray(new JsonObject
        {
            ["id"] = ApiKey,
            ["label"] = "server",
            ["allowedIps"] = new JsonArray(),
            ["createdAt"] = "2026-12-01T10:00:00.000Z",
            ["lastUsedAt"] = null,
            ["revokedAt"] = null,
        }),
    };

    private JsonObject Ping()
    {
        var target = WebhookUrl;
        if (target is null) return new JsonObject { ["delivered"] = false, ["status"] = null, ["error"] = "No webhook URL is configured for this account" };
        var eventId = "evt_test_" + Guid.NewGuid().ToString("N")[..8];
        var body = new JsonObject { ["id"] = eventId, ["type"] = "ping", ["createdAt"] = DateTimeOffset.UtcNow.ToString("O", CultureInfo.InvariantCulture), ["data"] = new JsonObject() }.ToJsonString();
        var ts = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds().ToString(CultureInfo.InvariantCulture);
        var signature = Convert.ToHexString(HMACSHA256.HashData(Encoding.UTF8.GetBytes(WebhookSecret), Encoding.UTF8.GetBytes(ts + "." + body))).ToLowerInvariant();
        try
        {
            using var http = new HttpClient();
            using var request = new HttpRequestMessage(HttpMethod.Post, target) { Content = new StringContent(body, Encoding.UTF8, "application/json") };
            request.Headers.TryAddWithoutValidation("User-Agent", "2Pay-Webhooks/1");
            request.Headers.Add("X-2Pay-Event-Id", eventId);
            request.Headers.Add("X-2Pay-Timestamp", ts);
            request.Headers.Add("X-2Pay-Signature", signature);
            // The mock answers under its lock; a short synchronous call keeps the model simple.
            using var response = http.Send(request);
            var ok = response.IsSuccessStatusCode;
            return new JsonObject { ["delivered"] = ok, ["status"] = (int)response.StatusCode, ["error"] = ok ? null : $"endpoint answered {(int)response.StatusCode}" };
        }
        catch (HttpRequestException e)
        {
            return new JsonObject { ["delivered"] = false, ["status"] = null, ["error"] = e.Message };
        }
    }

    private static JsonObject AssetRates(string asset)
    {
        JsonObject Side(string rate)
        {
            var fees = new JsonObject();
            foreach (var n in NetworksOf(asset)) fees[n] = n == "ERC20" ? "5" : "1";
            return new JsonObject { ["rate"] = rate, ["platformRate"] = "0.015", ["networkFees"] = fees, ["minAmount"] = "15", ["minUsdt"] = "15" };
        }
        return new JsonObject
        {
            ["asset"] = asset,
            ["buy"] = Side("1.7050"),
            ["sell"] = Side("1.6950"),
            ["buyNetworks"] = new JsonArray(NetworksOf(asset).Select(n => (JsonNode)JsonValue.Create(n)!).ToArray()),
            ["sellNetworks"] = new JsonArray(NetworksOf(asset).Where(n => n != "MANTLE").Select(n => (JsonNode)JsonValue.Create(n)!).ToArray()),
        };
    }

    private static JsonObject Rates()
    {
        var rates = AssetRates("USDT");
        rates["assets"] = new JsonArray(AssetRates("USDT"), AssetRates("USDC"));
        rates["ordersPaused"] = false;
        rates["fetchedAt"] = DateTimeOffset.UtcNow.ToString("O", CultureInfo.InvariantCulture);
        return rates;
    }

    private static JsonObject QuoteBody(JsonObject q)
    {
        var buy = (string)q["side"]! == "buy";
        var asset = (string)q["asset"]!;
        var rate = buy ? 1.705m : 1.695m;
        var amount = decimal.Parse((string)q["amount"]!, CultureInfo.InvariantCulture);
        var send = buy
            ? new JsonObject { ["amount"] = amount.ToString("F2", CultureInfo.InvariantCulture), ["currency"] = "AZN" }
            : new JsonObject { ["amount"] = amount.ToString("F6", CultureInfo.InvariantCulture), ["currency"] = asset };
        var receive = buy
            ? new JsonObject { ["amount"] = (amount / rate * 0.985m - 1).ToString("F6", CultureInfo.InvariantCulture), ["currency"] = asset }
            : new JsonObject { ["amount"] = ((amount - 1) * rate * 0.985m).ToString("F2", CultureInfo.InvariantCulture), ["currency"] = "AZN" };
        return new JsonObject
        {
            ["id"] = (string)q["id"]!,
            ["side"] = (string)q["side"]!,
            ["asset"] = asset,
            ["network"] = (string)q["network"]!,
            ["send"] = send,
            ["receive"] = receive,
            ["rate"] = rate.ToString("F4", CultureInfo.InvariantCulture),
            ["fees"] = new JsonObject { ["network"] = new JsonObject { ["amount"] = "1.000000", ["currency"] = asset }, ["platformRate"] = "0.015" },
            ["expiresAt"] = DateTimeOffset.FromUnixTimeMilliseconds((long)q["expiresAt"]!).ToString("O", CultureInfo.InvariantCulture),
        };
    }
}
