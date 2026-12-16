using System.Diagnostics;
using System.Text.Json;
using System.Text.Json.Nodes;
using Microsoft.AspNetCore.Http;
using Xunit;

namespace TwoPay.Sdk.Tests;

public sealed class ClientTests : IAsyncLifetime
{
    private const string TronWallet = "TQeQCrrsKMjjGHopKt2rGajrLTMzNJFRYw";

    private MockApi _api = null!;
    private TwoPayClient _client = null!;

    public async ValueTask InitializeAsync()
    {
        _api = await MockApi.StartAsync();
        _client = new TwoPayClient(new TwoPayClientOptions { ApiKey = _api.ApiKey, ApiSecret = _api.ApiSecret, BaseUrl = _api.Url, MaxRetries = 2 });
    }

    public async ValueTask DisposeAsync()
    {
        _client.Dispose();
        await _api.DisposeAsync();
    }

    private static string TxHash(int n) => n.ToString("x64", System.Globalization.CultureInfo.InvariantCulture);

    private async Task<Order> PlaceBuy(string clientOrderId)
    {
        var quote = await _client.Quotes.CreateAsync(QuoteRequest.ForBuy(1700.00m, Network.TRC20));
        return await _client.Orders.CreateAsync(OrderRequest.ForBuy(quote.Id, clientOrderId, TronWallet));
    }

    // Configuration

    [Fact]
    public void TakesTheEnvironmentFromTheKey()
    {
        using var sandbox = new TwoPayClient("tp_test_x", "s");
        Assert.Equal(TwoPayEnvironment.Sandbox, sandbox.Environment);
        Assert.Equal("https://api-sandbox.2pay.az", sandbox.BaseUrl);
        using var live = new TwoPayClient("tp_live_x", "s");
        Assert.Equal(TwoPayEnvironment.Live, live.Environment);
        Assert.Equal("https://api.2pay.az", live.BaseUrl);
        using var other = new TwoPayClient(new TwoPayClientOptions { ApiKey = "partner_x", ApiSecret = "s", Environment = TwoPayEnvironment.Sandbox });
        Assert.Equal(TwoPayEnvironment.Sandbox, other.Environment);
    }

    [Fact]
    public void RefusesAKeyOfTheOtherEnvironmentAnUnknownKeyAndMissingSecrets()
    {
        Assert.Contains("sandbox API, not live", Assert.Throws<ArgumentException>(() => new TwoPayClient(new TwoPayClientOptions { ApiKey = "tp_test_x", ApiSecret = "s", Environment = TwoPayEnvironment.Live })).Message);
        Assert.Throws<ArgumentException>(() => new TwoPayClient(new TwoPayClientOptions { ApiKey = "tp_live_x", ApiSecret = "s", Environment = TwoPayEnvironment.Sandbox }));
        Assert.Contains("tp_live_ or tp_test_", Assert.Throws<ArgumentException>(() => new TwoPayClient("abc", "s")).Message);
        Assert.Contains("ApiSecret", Assert.Throws<ArgumentException>(() => new TwoPayClient("tp_test_x", "")).Message);
        Assert.Contains("ApiKey", Assert.Throws<ArgumentException>(() => new TwoPayClient("", "s")).Message);
    }

    [Fact]
    public void TakesTheBaseUrlAsAnOriginWithOrWithoutV1()
    {
        Assert.Equal("https://api-sandbox.2pay.az", TwoPayClient.NormalizeBaseUrl("https://api-sandbox.2pay.az/v1"));
        Assert.Equal("https://api-sandbox.2pay.az", TwoPayClient.NormalizeBaseUrl("https://api-sandbox.2pay.az/v1/"));
        Assert.Equal("http://localhost:8080", TwoPayClient.NormalizeBaseUrl("http://localhost:8080/"));
        Assert.Contains("origin", Assert.Throws<ArgumentException>(() => TwoPayClient.NormalizeBaseUrl("https://example.com/proxy/v1")).Message);
        Assert.Contains("http", Assert.Throws<ArgumentException>(() => TwoPayClient.NormalizeBaseUrl("ftp://example.com")).Message);
        Assert.Contains("not a URL", Assert.Throws<ArgumentException>(() => TwoPayClient.NormalizeBaseUrl("not a url")).Message);
    }

    [Fact]
    public void ChecksRetryAndTimeoutOptions()
    {
        Assert.Throws<ArgumentException>(() => new TwoPayClient(new TwoPayClientOptions { ApiKey = "tp_test_x", ApiSecret = "s", MaxRetries = -1 }));
        Assert.Throws<ArgumentException>(() => new TwoPayClient(new TwoPayClientOptions { ApiKey = "tp_test_x", ApiSecret = "s", Timeout = TimeSpan.Zero }));
        Assert.Throws<ArgumentOutOfRangeException>(() => new RequestOptions { MaxRetries = 11 });
        Assert.Throws<ArgumentOutOfRangeException>(() => new RequestOptions { Timeout = TimeSpan.Zero });
    }

    // Signed requests

    [Fact]
    public async Task SignsEveryCallSoTheApiAcceptsItWithAFreshSignatureEachTime()
    {
        var rates = await _client.Rates.GetAsync();
        Assert.Contains(Network.TRC20, rates.BuyNetworks);
        Assert.Equal(5m, rates.Buy.NetworkFee(Network.ERC20));
        Assert.Equal(1.7050m, rates.Buy.Rate);
        await _client.Account.GetAsync();
        await _client.Orders.ListAsync(new ListOrdersOptions { Status = OrderStatus.Completed, Limit = 5 });
        var signed = _api.Requests;
        Assert.Equal(3, signed.Count);
        Assert.Equal(3, _api.Handled);
        Assert.Equal(3, signed.Select(r => r.Header("x-signature")).Distinct().Count());
        foreach (var r in signed)
        {
            Assert.Equal(_api.ApiKey, r.Header("x-api-key"));
            Assert.True(Math.Abs(long.Parse(r.Header("x-timestamp")!, System.Globalization.CultureInfo.InvariantCulture) - DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()) < 5_000);
            Assert.StartsWith($"2pay-sdk-dotnet/{SdkInfo.SdkVersion} dotnet/", r.Header("user-agent"));
        }
        Assert.Equal("/v1/orders?status=completed&limit=5", signed[2].Url);
    }

    [Fact]
    public async Task NeverSignsTwoRequestsAlikeEvenIdenticalOnesInTheSameMillisecond()
    {
        var results = await Task.WhenAll(Enumerable.Range(0, 25).Select(_ => _client.Rates.GetAsync()));
        Assert.Equal(25, results.Length);
        Assert.Equal(25, _api.Handled);
        Assert.Equal(25, _api.Requests.Select(r => r.Header("x-timestamp")).Distinct().Count());
    }

    [Fact]
    public async Task GivesTheAnswersDetailsInLastResponseWhichJsonLeavesOut()
    {
        var rates = await _client.Rates.GetAsync();
        Assert.Equal(new ResponseInfo(200, "req_1", "sandbox", false), rates.LastResponse);
        var json = JsonSerializer.Serialize(rates);
        Assert.DoesNotContain("LastResponse", json, StringComparison.OrdinalIgnoreCase);
    }

    [Fact]
    public async Task FetchesTheOpenApiDocumentWithoutSigningIt()
    {
        var yaml = await _client.GetOpenApiAsync();
        Assert.StartsWith("openapi: 3.1.0", yaml);
        Assert.Null(_api.Last.Header("x-signature"));
    }

    [Fact]
    public async Task SurfacesTheApisRefusalOfAKeyOfTheOtherEnvironment()
    {
        await using var live = await MockApi.StartAsync("live");
        using var wrong = new TwoPayClient(new TwoPayClientOptions { ApiKey = "tp_test_abc", ApiSecret = "s", BaseUrl = live.Url });
        var e = await Assert.ThrowsAsync<TwoPayApiException>(() => wrong.Rates.GetAsync());
        Assert.Equal(401, e.Status);
        Assert.Equal("INVALID_SIGNATURE", e.Code);
        Assert.Equal(ErrorCode.InvalidSignature, e.ErrorCode);
        Assert.Equal("live", e.Environment);
        Assert.Contains("sandbox key", e.Message);
    }

    [Fact]
    public async Task IsRefusedWithAWrongSecret()
    {
        using var wrong = new TwoPayClient(new TwoPayClientOptions { ApiKey = _api.ApiKey, ApiSecret = "tps_wrong", BaseUrl = _api.Url });
        var e = await Assert.ThrowsAsync<TwoPayApiException>(() => wrong.Rates.GetAsync());
        Assert.Equal(401, e.Status);
        Assert.Equal("INVALID_SIGNATURE", e.Code);
        Assert.Equal("req_1", e.RequestId);
    }

    // Buying

    [Fact]
    public async Task ReadsEveryStablecoinsRatesAndBuysUsdcWithItsAsset()
    {
        var rates = await _client.Rates.GetAsync();
        Assert.Equal(Asset.USDT, rates.Asset);
        Assert.Equal(new[] { Asset.USDT, Asset.USDC }, rates.Assets.Select(a => a.Asset));
        var usdc = rates.FindAsset(Asset.USDC);
        Assert.NotNull(usdc);
        Assert.DoesNotContain(Network.TRC20, usdc!.BuyNetworks);
        Assert.Equal(15m, usdc.Buy.MinAmount);
        Assert.Equal(15m, rates.Buy.MinUsdt);

        var quote = await _client.Quotes.CreateAsync(QuoteRequest.ForBuy(Asset.USDC, 1700m, Network.BEP20));
        Assert.True(JsonNode.DeepEquals(JsonNode.Parse("{\"side\":\"buy\",\"asset\":\"USDC\",\"amount\":\"1700\",\"network\":\"BEP20\"}"), JsonNode.Parse(_api.Last.Body)));
        Assert.Equal(Asset.USDC, quote.Asset);
        Assert.Equal(Currency.USDC, quote.Receive.Currency);
        var order = await _client.Orders.CreateAsync(OrderRequest.ForBuy(quote.Id, "usdc-1", "0x52908400098527886E0F7030069857D2E4169EE7"));
        Assert.Equal(Asset.USDC, order.Asset);
        Assert.Equal(Currency.USDC, order.Receive.Currency);

        var e = await Assert.ThrowsAsync<TwoPayApiException>(() => _client.Quotes.CreateAsync(QuoteRequest.ForSell(Asset.USDC, 100m, Network.TRC20)));
        Assert.Equal(ErrorCode.UnsupportedNetwork, e.ErrorCode);
        Assert.Throws<ArgumentException>(() => QuoteRequest.ForBuy(Asset.Unknown, 100m, Network.BEP20));
    }

    [Fact]
    public async Task QuotesOrdersReportsThePaymentAndCompletesInTheSandbox()
    {
        var quote = await _client.Quotes.CreateAsync(QuoteRequest.ForBuy(1700m, Network.TRC20));
        Assert.Equal(1700.00m, quote.Send.Amount);
        Assert.Equal("1700.00", quote.Send.Amount.ToString(System.Globalization.CultureInfo.InvariantCulture));
        Assert.Equal(Currency.AZN, quote.Send.Currency);
        Assert.Equal("{\"side\":\"buy\",\"amount\":\"1700\",\"network\":\"TRC20\"}", _api.Last.Body);
        var order = await _client.Orders.CreateAsync(OrderRequest.ForBuy(quote.Id, "inv-2026:12.1", TronWallet));
        Assert.Equal(201, order.LastResponse!.Status);
        Assert.False(order.LastResponse.IdempotentReplayed);
        Assert.Equal(OrderStatus.PendingPayment, order.Status);
        Assert.Equal(Side.Buy, order.Side);
        Assert.Equal("bank_transfer", order.PaymentInstructions.Method);
        Assert.True(order.PaymentDeadline > DateTimeOffset.UtcNow);

        var paid = await _client.Orders.SubmitPaymentAsync(order.Id, PaymentRequest.ForReference("FT2610150042"));
        Assert.Equal(OrderStatus.PaymentSubmitted, paid.Status);
        var done = await _client.Sandbox.SimulateAsync("inv-2026:12.1", SimulateRequest.Complete());
        Assert.Equal(OrderStatus.Completed, done.Status);
        Assert.True(done.Status.IsFinal());
        Assert.Equal(new string('f', 64), done.PayoutTxHash);
        Assert.Equal(order.Id, (await _client.Orders.GetAsync("inv-2026:12.1")).Id);
        // The clientOrderId travels in the path as it is (":" is allowed there), signed as sent.
        Assert.Contains(_api.Requests, r => r.Url == "/v1/orders/inv-2026:12.1");
    }

    [Fact]
    public async Task ReturnsTheSameOrderForTheSameClientOrderIdAndQuoteAndRefusesItWithAnotherQuote()
    {
        const string wallet = "0x52908400098527886E0F7030069857D2E4169EE7";
        var quote = await _client.Quotes.CreateAsync(QuoteRequest.ForBuy(500.00m, Network.BEP20));
        var first = await _client.Orders.CreateAsync(OrderRequest.ForBuy(quote.Id, "inv-7", wallet));
        var again = await _client.Orders.CreateAsync(OrderRequest.ForBuy(quote.Id, "inv-7", wallet));
        Assert.Equal(first.Id, again.Id);
        Assert.Equal(200, again.LastResponse!.Status);
        Assert.True(again.LastResponse.IdempotentReplayed);

        var other = await _client.Quotes.CreateAsync(QuoteRequest.ForBuy(500.00m, Network.BEP20));
        var e = await Assert.ThrowsAsync<TwoPayApiException>(() => _client.Orders.CreateAsync(OrderRequest.ForBuy(other.Id, "inv-7", TronWallet)));
        Assert.Equal(409, e.Status);
        Assert.Equal(ErrorCode.IdempotencyConflict, e.ErrorCode);
        Assert.Equal(1, _api.OrderCount);
    }

    [Fact]
    public async Task CancelsAnUnpaidOrderOnce()
    {
        var order = await PlaceBuy("inv-cancel");
        Assert.Equal(OrderStatus.Cancelled, (await _client.Orders.CancelAsync(order.Id)).Status);
        var e = await Assert.ThrowsAsync<TwoPayApiException>(() => _client.Orders.CancelAsync(order.Id));
        Assert.Equal(409, e.Status);
        Assert.Equal("ORDER_NOT_CANCELLABLE", e.Code);
    }

    // Selling

    [Fact]
    public async Task PaysAnUnderpaidSaleForTheUsdtThatArrivedAndPausesTheDepositAddress()
    {
        var quote = await _client.Quotes.CreateAsync(QuoteRequest.ForSell(1000m, Network.TRC20));
        var order = await _client.Orders.CreateAsync(OrderRequest.ForSell(quote.Id, "sell-1"));
        Assert.Equal($"{{\"quoteId\":\"{quote.Id}\",\"clientOrderId\":\"sell-1\"}}", _api.Last.Body);
        Assert.Equal("crypto_deposit", order.PaymentInstructions.Method);
        Assert.Equal(Network.TRC20, order.PaymentInstructions.Network);
        Assert.Null(order.PaymentInstructions.Paused);
        Assert.True((await _client.Sandbox.SimulateAsync(order.Id, SimulateRequest.PauseDeposit())).PaymentInstructions.Paused);
        Assert.Null((await _client.Sandbox.SimulateAsync(order.Id, SimulateRequest.ResumeDeposit())).PaymentInstructions.Paused);
        await _client.Orders.SubmitPaymentAsync(order.Id, PaymentRequest.ForTxHash(TxHash(1)));
        var done = await _client.Sandbox.SimulateAsync(order.Id, SimulateRequest.Complete(500m));
        Assert.True(done.Payout!.Adjusted);
        Assert.Equal(500.000000m, done.Payout.Usdt.Amount);
        Assert.Equal(Currency.USDT, done.Payout.Usdt.Currency);
        // The request body went out as JSON with only the fields given.
        Assert.True(JsonNode.DeepEquals(JsonNode.Parse("{\"action\":\"complete\",\"usdtReceived\":\"500\"}"), JsonNode.Parse(_api.Last.Body)));
    }

    [Fact]
    public async Task RejectsAndExpiresInTheSandbox()
    {
        var a = await PlaceBuy("rej-1");
        await _client.Orders.SubmitPaymentAsync(a.Id, PaymentRequest.ForReference("FT-1"));
        var rejected = await _client.Sandbox.SimulateAsync(a.Id, SimulateRequest.Reject("Ödəyicinin adı uyğun gəlmir"));
        Assert.Equal(OrderStatus.Rejected, rejected.Status);
        Assert.Equal("Ödəyicinin adı uyğun gəlmir", rejected.RejectionReason);
        var b = await PlaceBuy("exp-1");
        Assert.Equal(OrderStatus.Expired, (await _client.Sandbox.SimulateAsync(b.Id, SimulateRequest.Expire())).Status);
    }

    [Fact]
    public async Task DoesNotSendSimulateWithALiveKey()
    {
        using var live = new TwoPayClient(new TwoPayClientOptions { ApiKey = "tp_live_x", ApiSecret = "s", BaseUrl = _api.Url });
        var e = await Assert.ThrowsAsync<InvalidOperationException>(() => live.Sandbox.SimulateAsync("x", SimulateRequest.Complete()));
        Assert.Contains("sandbox", e.Message);
        Assert.Empty(_api.Requests);
    }

    // Listing

    [Fact]
    public async Task PagesWithTheCursorAsGivenPercentEncodedAndSignedAsSent()
    {
        for (var i = 0; i < 5; i++) await PlaceBuy($"page-{i}");
        var first = await _client.Orders.ListAsync(new ListOrdersOptions { Limit = 2 });
        Assert.Equal(new[] { "page-4", "page-3" }, first.Data.Select(o => o.ClientOrderId));
        Assert.EndsWith("=", first.NextCursor);
        var second = await _client.Orders.ListAsync(new ListOrdersOptions { Limit = 2, Cursor = first.NextCursor });
        Assert.Equal(new[] { "page-2", "page-1" }, second.Data.Select(o => o.ClientOrderId));
        Assert.Equal($"/v1/orders?limit=2&cursor={Uri.EscapeDataString(first.NextCursor!)}", _api.Last.Url);

        var all = new List<string>();
        await foreach (var order in _client.Orders.ListAllAsync(new ListOrdersOptions { Limit = 2 })) all.Add(order.ClientOrderId);
        Assert.Equal(new[] { "page-4", "page-3", "page-2", "page-1", "page-0" }, all);

        await _client.Orders.CancelAsync("page-0");
        var cancelled = new List<string>();
        await foreach (var order in _client.Orders.ListAllAsync(new ListOrdersOptions { Status = OrderStatus.Cancelled })) cancelled.Add(order.ClientOrderId);
        Assert.Equal(new[] { "page-0" }, cancelled);
    }

    [Fact]
    public async Task RefusesAnOrderIdThatCantTravelInThePath()
    {
        foreach (var id in new[] { "", ".", "..", "a/b", "x?y", "ö", new string('a', 65), null })
        {
            await Assert.ThrowsAsync<ArgumentException>(() => _client.Orders.GetAsync(id!));
        }
        Assert.Empty(_api.Requests);
    }

    [Fact]
    public void EncodesQueryValuesAsEncodeUriComponent()
    {
        Assert.Equal("b2Zmc2V0OjI%3D%2B%2F", Transport.Encode("b2Zmc2V0OjI=+/"));
        Assert.Equal("a%20b-_.!~*'()%C3%B6", Transport.Encode("a b-_.!~*'()ö"));
    }

    // Errors and retries

    [Fact]
    public async Task ThrowsTheApisCodeAndMessage()
    {
        var e = await Assert.ThrowsAsync<TwoPayApiException>(() => _client.Quotes.CreateAsync(new QuoteRequest(Side.Buy, "17.001", Network.TRC20)));
        Assert.Equal(400, e.Status);
        Assert.Equal(ErrorCode.ValidationError, e.ErrorCode);
        Assert.Equal("amount: malformed", e.Message);
        Assert.Equal("sandbox", e.Environment);
        Assert.StartsWith("req_", e.RequestId);
    }

    [Fact]
    public async Task KeepsACodeItDoesNotKnow()
    {
        _api.AddFault(new MockApi.Fault { Match = "GET /v1/account", Status = 418, Code = "NEW_CODE" });
        var e = await Assert.ThrowsAsync<TwoPayApiException>(() => _client.Account.GetAsync());
        Assert.Equal("NEW_CODE", e.Code);
        Assert.Equal(ErrorCode.Unknown, e.ErrorCode);
    }

    [Fact]
    public async Task RetriesAReadAfterAServerErrorSigningItAgain()
    {
        _api.AddFault(new MockApi.Fault { Match = "GET /v1/rates", Status = 503, Code = "SERVICE_UNAVAILABLE" });
        Assert.False((await _client.Rates.GetAsync()).OrdersPaused);
        var requests = _api.Requests;
        Assert.Equal(2, requests.Count);
        Assert.NotEqual(requests[0].Header("x-signature"), requests[1].Header("x-signature"));
    }

    [Fact]
    public async Task DoesNotRetryAQuoteAfterAServerErrorButDoesAfter429AndRateUnavailable()
    {
        _api.AddFault(new MockApi.Fault { Match = "POST /v1/quotes", Status = 500, Code = "INTERNAL_ERROR" });
        var e = await Assert.ThrowsAsync<TwoPayApiException>(() => _client.Quotes.CreateAsync(QuoteRequest.ForBuy(100.00m, Network.TRC20)));
        Assert.Equal(500, e.Status);
        Assert.Single(_api.Requests);

        _api.AddFault(new MockApi.Fault { Match = "POST /v1/quotes", Status = 429, Code = "RATE_LIMITED", Headers = { ["Retry-After"] = "0" } });
        _api.AddFault(new MockApi.Fault { Match = "POST /v1/quotes", Status = 503, Code = "RATE_UNAVAILABLE" });
        Assert.NotEmpty((await _client.Quotes.CreateAsync(QuoteRequest.ForBuy(100.00m, Network.TRC20))).Id);
        Assert.Equal(4, _api.Requests.Count);
    }

    [Fact]
    public async Task DoesNotWaitLongerThan30SecondsForRetryAfter()
    {
        _api.AddFault(new MockApi.Fault { Match = "GET /v1/rates", Status = 429, Code = "RATE_LIMITED", Headers = { ["Retry-After"] = "120" } });
        var watch = Stopwatch.StartNew();
        Assert.Equal(429, (await Assert.ThrowsAsync<TwoPayApiException>(() => _client.Rates.GetAsync())).Status);
        Assert.True(watch.Elapsed < TimeSpan.FromSeconds(5));
        Assert.Single(_api.Requests);
    }

    [Fact]
    public async Task StopsAfterMaxRetries()
    {
        _api.AddFault(new MockApi.Fault { Match = "GET /v1/account", Status = 503, Code = "SERVICE_UNAVAILABLE", Times = 10 });
        var e = await Assert.ThrowsAsync<TwoPayApiException>(() => _client.Account.GetAsync(new RequestOptions { MaxRetries = 1 }));
        Assert.Equal(503, e.Status);
        Assert.Equal(2, _api.Requests.Count);
    }

    [Fact]
    public async Task RetriesAnOrderWhoseAnswerWasLostAndGetsTheOneOrderBack()
    {
        var quote = await _client.Quotes.CreateAsync(QuoteRequest.ForBuy(300.00m, Network.TRC20));
        _api.AddFault(new MockApi.Fault { Match = "POST /v1/orders", Drop = "after" });
        var order = await _client.Orders.CreateAsync(OrderRequest.ForBuy(quote.Id, "lost-1", TronWallet));
        Assert.True(order.LastResponse!.IdempotentReplayed);
        Assert.Equal(1, _api.OrderCount);
    }

    [Fact]
    public async Task DoesNotResendAPaymentNoticeWhoseAnswerWasLost()
    {
        var order = await PlaceBuy("pay-lost");
        _api.AddFault(new MockApi.Fault { Match = "POST /v1/orders/", Drop = "after" });
        var e = await Assert.ThrowsAsync<TwoPayConnectionException>(() => _client.Orders.SubmitPaymentAsync(order.Id, PaymentRequest.ForReference("FT-9")));
        Assert.False(e.TimedOut);
        Assert.Equal(OrderStatus.PaymentSubmitted, (await _client.Orders.GetAsync(order.Id)).Status);
    }

    [Fact]
    public async Task TimesOut()
    {
        _api.AddFault(new MockApi.Fault { Match = "GET /v1/rates", DelayMs = 1_000 });
        var e = await Assert.ThrowsAsync<TwoPayConnectionException>(() => _client.Rates.GetAsync(new RequestOptions { Timeout = TimeSpan.FromMilliseconds(150), MaxRetries = 0 }));
        Assert.True(e.TimedOut);
    }

    [Fact]
    public async Task CanBeCancelled()
    {
        _api.AddFault(new MockApi.Fault { Match = "GET /v1/rates", DelayMs = 1_000 });
        using var cts = new CancellationTokenSource(TimeSpan.FromMilliseconds(100));
        await Assert.ThrowsAnyAsync<OperationCanceledException>(() => _client.Rates.GetAsync(cancellationToken: cts.Token));
    }

    [Fact]
    public async Task KeepsTheStatusOfAnAnswerThatIsNotTheApisJson()
    {
        _api.AddFault(new MockApi.Fault { Match = "GET /v1/account", Status = 502, RawBody = "<html>Bad gateway</html>", Times = 3 });
        var e = await Assert.ThrowsAsync<TwoPayApiException>(() => _client.Account.GetAsync());
        Assert.Equal(502, e.Status);
        Assert.Equal("HTTP_502", e.Code);
        Assert.Equal("<html>Bad gateway</html>", e.Message);
    }

    [Fact]
    public async Task ReadsTheAccount()
    {
        var account = await _client.Account.GetAsync();
        Assert.Equal("Mock Bank", account.Name);
        Assert.Equal(100000.00m, account.MaxOrderAzn);
        Assert.Equal(_api.ApiKey, account.Keys[0].Id);
        Assert.Null(account.Keys[0].LastUsedAt);
    }

    // Webhooks

    [Fact]
    public async Task ReceivesTheSignedPingThatWebhooksTestSendsAndVerifiesIt()
    {
        var received = new List<WebhookEvent>();
        var secret = _api.WebhookSecret;
        var (receiver, url) = await LocalServer.StartAsync(async ctx =>
        {
            using var buffer = new MemoryStream();
            await ctx.Request.Body.CopyToAsync(buffer);
            try
            {
                // ASP.NET Core: a header lookup that ignores letter case.
                lock (received) received.Add(TwoPayWebhooks.Verify(buffer.ToArray(), name => ctx.Request.Headers[name], secret));
                ctx.Response.StatusCode = StatusCodes.Status204NoContent;
            }
            catch (TwoPayWebhookException)
            {
                ctx.Response.StatusCode = StatusCodes.Status400BadRequest;
            }
        });
        await using (receiver)
        {
            var noUrl = await _client.Webhooks.TestAsync();
            Assert.False(noUrl.Delivered);
            Assert.Null(noUrl.Status);
            _api.WebhookUrl = url + "/hooks/2pay";
            var result = await _client.Webhooks.TestAsync();
            Assert.True(result.Delivered);
            Assert.Equal(204, result.Status);
            Assert.Null(result.Error);
            Assert.Single(received);
            Assert.True(received[0].IsPing);
            _api.WebhookSecret = "whsec_rotated";
            var refused = await _client.Webhooks.TestAsync();
            Assert.False(refused.Delivered);
            Assert.Equal(400, refused.Status);
            Assert.Equal("", _api.Last.Body);
        }
    }
}
