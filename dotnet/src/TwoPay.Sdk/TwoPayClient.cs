using System;
using System.Collections.Generic;
using System.Net.Http;
using System.Runtime.CompilerServices;
using System.Text;
using System.Threading;
using System.Threading.Tasks;

namespace TwoPay.Sdk;

/// <summary>Settings of a <see cref="TwoPayClient"/>.</summary>
public sealed class TwoPayClientOptions
{
    /// <summary>Key id: <c>tp_live_…</c> (live) or <c>tp_test_…</c> (sandbox).</summary>
    public string ApiKey { get; set; } = "";

    /// <summary>The key's secret (<c>tps_…</c>). Keep it on your servers, in a secrets manager.</summary>
    public string ApiSecret { get; set; } = "";

    /// <summary>Defaults to the key's environment.</summary>
    public TwoPayEnvironment? Environment { get; set; }

    /// <summary>Another address for the API, e.g. a local mock: an origin such as <c>http://localhost:8080</c>, optionally with <c>/v1</c>.</summary>
    public string? BaseUrl { get; set; }

    /// <summary>Per attempt (default 30 seconds).</summary>
    public TimeSpan Timeout { get; set; } = TimeSpan.FromSeconds(30);

    /// <summary>Extra attempts after a failure that is safe to retry (default 2; 0 turns retries off; at most 10).</summary>
    public int MaxRetries { get; set; } = 2;

    /// <summary>
    /// Your own <see cref="HttpClient"/> (e.g. from <c>IHttpClientFactory</c>, or with a proxy). It should not follow
    /// redirects; the client does not dispose it. Without one the client makes and owns its own.
    /// </summary>
    public HttpClient? HttpClient { get; set; }

    /// <summary>Appended to the SDK's User-Agent, e.g. <c>acme-treasury/3.1</c>.</summary>
    public string? UserAgent { get; set; }
}

/// <summary>
/// Client of the 2Pay B2B API v1. It signs every request (HMAC-SHA256 over the timestamp, method,
/// path with query and body hash, with a fresh timestamp on every attempt), retries what is safe to
/// retry, and throws <see cref="TwoPayApiException"/> with the API's stable code. Thread-safe: make one
/// and keep it (a singleton in dependency injection).
/// </summary>
/// <example>
/// <code>
/// using var twopay = new TwoPayClient(new TwoPayClientOptions
/// {
///     ApiKey = Environment.GetEnvironmentVariable("TWOPAY_API_KEY")!,
///     ApiSecret = Environment.GetEnvironmentVariable("TWOPAY_API_SECRET")!,
/// });
/// var quote = await twopay.Quotes.CreateAsync(QuoteRequest.ForBuy(1700.00m, Network.TRC20));
/// </code>
/// </example>
public sealed class TwoPayClient : IDisposable
{
    private readonly Transport _transport;

    /// <summary>A client with a key and its secret; the key's prefix picks the environment.</summary>
    public TwoPayClient(string apiKey, string apiSecret)
        : this(new TwoPayClientOptions { ApiKey = apiKey, ApiSecret = apiSecret })
    {
    }

    /// <summary>A client with the given settings.</summary>
    /// <exception cref="ArgumentException">For a missing key or secret, a key of the other environment, or a bad setting.</exception>
    public TwoPayClient(TwoPayClientOptions options)
    {
        ArgumentNullException.ThrowIfNull(options);
        var apiKey = options.ApiKey?.Trim() ?? "";
        var apiSecret = options.ApiSecret?.Trim() ?? "";
        if (apiKey.Length == 0) throw new ArgumentException("ApiKey is required", nameof(options));
        if (apiSecret.Length == 0) throw new ArgumentException("ApiSecret is required", nameof(options));
        var fromKey = TwoPayEnvironments.FromKey(apiKey);
        if (fromKey is { } k && options.Environment is { } e && e != k)
        {
            throw new ArgumentException($"A {k.KeyPrefix()} key belongs to the {k.Id()} API, not {e.Id()}", nameof(options));
        }
        Environment = options.Environment ?? fromKey
            ?? throw new ArgumentException("ApiKey must start with tp_live_ or tp_test_ (or set the Environment)", nameof(options));
        if (options.Timeout <= TimeSpan.Zero) throw new ArgumentException("Timeout must be positive", nameof(options));
        if (options.MaxRetries is < 0 or > 10) throw new ArgumentException("MaxRetries must be from 0 to 10", nameof(options));
        BaseUrl = NormalizeBaseUrl(options.BaseUrl ?? Environment.BaseUrl());

        var http = options.HttpClient;
        var owns = http is null;
        http ??= new HttpClient(new SocketsHttpHandler
        {
            AllowAutoRedirect = false,
            PooledConnectionLifetime = TimeSpan.FromMinutes(5),
            ConnectTimeout = TimeSpan.FromSeconds(10),
        })
        {
            // Each attempt has its own timeout.
            Timeout = System.Threading.Timeout.InfiniteTimeSpan,
        };
        var userAgent = $"2pay-sdk-dotnet/{SdkInfo.SdkVersion} dotnet/{System.Environment.Version}"
            + (string.IsNullOrEmpty(options.UserAgent) ? "" : " " + options.UserAgent);
        _transport = new Transport(apiKey, apiSecret, BaseUrl, userAgent, http, owns, options.Timeout, options.MaxRetries);
        Rates = new RatesApi(_transport);
        Quotes = new QuotesApi(_transport);
        Orders = new OrdersApi(_transport);
        Account = new AccountApi(_transport);
        Webhooks = new WebhooksApi(_transport);
        Sandbox = new SandboxApi(_transport, Environment);
    }

    /// <summary><see cref="TwoPayEnvironment.Live"/> or <see cref="TwoPayEnvironment.Sandbox"/>.</summary>
    public TwoPayEnvironment Environment { get; }

    /// <summary>The origin requests go to, e.g. <c>https://api.2pay.az</c>.</summary>
    public string BaseUrl { get; }

    /// <summary><c>GET /v1/rates</c>.</summary>
    public RatesApi Rates { get; }

    /// <summary><c>POST /v1/quotes</c>.</summary>
    public QuotesApi Quotes { get; }

    /// <summary>Orders: create, get, list, payment notice, cancel.</summary>
    public OrdersApi Orders { get; }

    /// <summary><c>GET /v1/account</c>.</summary>
    public AccountApi Account { get; }

    /// <summary><c>POST /v1/webhooks/test</c>. To verify deliveries, see <see cref="TwoPayWebhooks"/>.</summary>
    public WebhooksApi Webhooks { get; }

    /// <summary>The sandbox's simulator (sandbox keys only).</summary>
    public SandboxApi Sandbox { get; }

    /// <summary>The OpenAPI 3.1 document of the API, as YAML text (not signed).</summary>
    public Task<string> GetOpenApiAsync(RequestOptions? options = null, CancellationToken cancellationToken = default) =>
        _transport.TextAsync(Operations.GetOpenApi, options, cancellationToken);

    /// <summary>Disposes the client's own <see cref="HttpClient"/> (not one you gave it).</summary>
    public void Dispose() => _transport.Dispose();

    internal static string NormalizeBaseUrl(string raw)
    {
        if (!Uri.TryCreate(raw, UriKind.Absolute, out var uri)) throw new ArgumentException("BaseUrl is not a URL: " + raw);
        if (uri.Scheme != Uri.UriSchemeHttps && uri.Scheme != Uri.UriSchemeHttp) throw new ArgumentException("BaseUrl must be http(s): " + raw);
        if (string.IsNullOrEmpty(uri.Host)) throw new ArgumentException("BaseUrl has no host: " + raw);
        var path = uri.AbsolutePath.TrimEnd('/');
        if ((path.Length > 0 && path != "/v1") || uri.Query.Length > 0 || uri.Fragment.Length > 0 || raw.Contains('#', StringComparison.Ordinal))
        {
            throw new ArgumentException("BaseUrl must be the API's origin, e.g. https://api.2pay.az (optionally ending in /v1): " + raw);
        }
        return uri.GetLeftPart(UriPartial.Authority);
    }
}

/// <summary>Current prices and fees.</summary>
public sealed class RatesApi
{
    private readonly Transport _transport;

    internal RatesApi(Transport transport) => _transport = transport;

    /// <summary>Rates and fees, the networks open for buying and selling, and whether new orders are paused.</summary>
    public Task<Rates> GetAsync(RequestOptions? options = null, CancellationToken cancellationToken = default) =>
        _transport.CallAsync<Rates>(Operations.GetRates, null, null, null, options, cancellationToken);
}

/// <summary>Quotes: a price locked for 5 minutes.</summary>
public sealed class QuotesApi
{
    private readonly Transport _transport;

    internal QuotesApi(Transport transport) => _transport = transport;

    /// <summary>Locks a price for 5 minutes; a quote is good for one order.</summary>
    public Task<Quote> CreateAsync(QuoteRequest request, RequestOptions? options = null, CancellationToken cancellationToken = default)
    {
        ArgumentNullException.ThrowIfNull(request);
        return _transport.CallAsync<Quote>(Operations.CreateQuote, null, null, request, options, cancellationToken);
    }
}

/// <summary>Your orders. Every <c>id</c> is 2Pay's order id or your <c>clientOrderId</c>.</summary>
public sealed class OrdersApi
{
    private readonly Transport _transport;

    internal OrdersApi(Transport transport) => _transport = transport;

    /// <summary>
    /// Places an order from a quote. Idempotent on <c>clientOrderId</c>: the same call again returns the order
    /// placed before (<c>LastResponse.IdempotentReplayed</c>), so it is safe to retry, and the SDK does.
    /// </summary>
    public Task<Order> CreateAsync(OrderRequest request, RequestOptions? options = null, CancellationToken cancellationToken = default)
    {
        ArgumentNullException.ThrowIfNull(request);
        return _transport.CallAsync<Order>(Operations.CreateOrder, null, null, request, options, cancellationToken);
    }

    /// <summary>One of your orders, by 2Pay id or by your <c>clientOrderId</c>.</summary>
    public Task<Order> GetAsync(string id, RequestOptions? options = null, CancellationToken cancellationToken = default) =>
        _transport.CallAsync<Order>(Operations.GetOrder, id, null, null, options, cancellationToken);

    /// <summary>One page of your orders, newest first.</summary>
    public Task<OrderPage> ListAsync(ListOrdersOptions? query = null, RequestOptions? options = null, CancellationToken cancellationToken = default) =>
        _transport.CallAsync<OrderPage>(Operations.ListOrders, null, Query(query), null, options, cancellationToken);

    /// <summary>Every order matching <paramref name="query"/> (its cursor ignored), newest first, fetching pages as you go.</summary>
    public async IAsyncEnumerable<Order> ListAllAsync(ListOrdersOptions? query = null, RequestOptions? options = null, [EnumeratorCancellation] CancellationToken cancellationToken = default)
    {
        var next = (query ?? new ListOrdersOptions()) with { Cursor = null };
        while (true)
        {
            var page = await ListAsync(next, options, cancellationToken).ConfigureAwait(false);
            foreach (var order in page.Data) yield return order;
            if (page.NextCursor is null) yield break;
            next = next with { Cursor = page.NextCursor };
        }
    }

    /// <summary>Reports your payment: <see cref="PaymentRequest.ForReference"/> (buy) or <see cref="PaymentRequest.ForTxHash"/> (sell).</summary>
    public Task<Order> SubmitPaymentAsync(string id, PaymentRequest request, RequestOptions? options = null, CancellationToken cancellationToken = default)
    {
        ArgumentNullException.ThrowIfNull(request);
        return _transport.CallAsync<Order>(Operations.SubmitPayment, id, null, request, options, cancellationToken);
    }

    /// <summary>Cancels an order that is still <c>pending_payment</c>.</summary>
    public Task<Order> CancelAsync(string id, RequestOptions? options = null, CancellationToken cancellationToken = default) =>
        _transport.CallAsync<Order>(Operations.CancelOrder, id, null, null, options, cancellationToken);

    private static string? Query(ListOrdersOptions? query)
    {
        if (query is null) return null;
        var q = new StringBuilder();
        if (query.Status is { } status) q.Append("&status=").Append(Transport.Encode(status.ToApiValue()));
        if (query.Limit is { } limit) q.Append("&limit=").Append(limit.ToString(System.Globalization.CultureInfo.InvariantCulture));
        if (!string.IsNullOrEmpty(query.Cursor)) q.Append("&cursor=").Append(Transport.Encode(query.Cursor));
        return q.Length == 0 ? null : "?" + q.ToString(1, q.Length - 1);
    }
}

/// <summary>Your company as 2Pay has it on file.</summary>
public sealed class AccountApi
{
    private readonly Transport _transport;

    internal AccountApi(Transport transport) => _transport = transport;

    /// <summary>Your company, limits, payout account, webhook URL and API keys.</summary>
    public Task<Account> GetAsync(RequestOptions? options = null, CancellationToken cancellationToken = default) =>
        _transport.CallAsync<Account>(Operations.GetAccount, null, null, null, options, cancellationToken);
}

/// <summary>Your webhook. To verify deliveries, see <see cref="TwoPayWebhooks"/>.</summary>
public sealed class WebhooksApi
{
    private readonly Transport _transport;

    internal WebhooksApi(Transport transport) => _transport = transport;

    /// <summary>Sends a signed <c>ping</c> event to your webhook URL now and reports the result.</summary>
    public Task<WebhookTestResult> TestAsync(RequestOptions? options = null, CancellationToken cancellationToken = default) =>
        _transport.CallAsync<WebhookTestResult>(Operations.TestWebhook, null, null, null, options, cancellationToken);
}

/// <summary>The sandbox's simulator: works with a sandbox (<c>tp_test_</c>) key only.</summary>
public sealed class SandboxApi
{
    private readonly Transport _transport;
    private readonly TwoPayEnvironment _environment;

    internal SandboxApi(Transport transport, TwoPayEnvironment environment)
    {
        _transport = transport;
        _environment = environment;
    }

    /// <summary>
    /// Completes, rejects or expires a sandbox order now, or pauses and resumes 2Pay's deposit address on a
    /// sell order's network for your company.
    /// </summary>
    /// <exception cref="InvalidOperationException">With a live key, before anything is sent.</exception>
    public Task<Order> SimulateAsync(string id, SimulateRequest request, RequestOptions? options = null, CancellationToken cancellationToken = default)
    {
        ArgumentNullException.ThrowIfNull(request);
        if (_environment != TwoPayEnvironment.Sandbox) throw new InvalidOperationException("Sandbox.SimulateAsync works only with a sandbox (tp_test_) key");
        return _transport.CallAsync<Order>(Operations.SimulateOrder, id, null, request, options, cancellationToken);
    }
}
