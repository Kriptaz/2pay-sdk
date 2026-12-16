using System.Security.Cryptography;
using Xunit;

namespace TwoPay.Sdk.Tests;

/// <summary>
/// End to end against a real 2Pay sandbox: https://api-sandbox.2pay.az, or a local stack. Skipped
/// unless a sandbox key is set:
/// <code>
/// TWOPAY_SANDBOX_API_KEY=tp_test_… TWOPAY_SANDBOX_API_SECRET=tps_… \
/// [TWOPAY_SANDBOX_BASE_URL=http://localhost:8080] dotnet test -- --filter-class TwoPay.Sdk.Tests.SandboxE2ETests
/// </code>
/// </summary>
public sealed class SandboxE2ETests
{
    private static readonly string? ApiKey = System.Environment.GetEnvironmentVariable("TWOPAY_SANDBOX_API_KEY");
    private static readonly string? ApiSecret = System.Environment.GetEnvironmentVariable("TWOPAY_SANDBOX_API_SECRET");
    private static readonly string? BaseUrl = System.Environment.GetEnvironmentVariable("TWOPAY_SANDBOX_BASE_URL");
    private static readonly string Run = "sdk-dotnet-" + DateTimeOffset.UtcNow.ToUnixTimeMilliseconds().ToString("x", System.Globalization.CultureInfo.InvariantCulture);
    private const string Evm = "0x52908400098527886E0F7030069857D2E4169EE7";

    /// <summary>A receiving wallet that passes the offline checks, per network family.</summary>
    private static readonly Dictionary<Network, string> Wallets = new()
    {
        [Network.TRC20] = "TQeQCrrsKMjjGHopKt2rGajrLTMzNJFRYw",
        [Network.BEP20] = Evm,
        [Network.ERC20] = Evm,
        [Network.ARBITRUM] = Evm,
        [Network.AVAXC] = Evm,
        [Network.MANTLE] = Evm,
    };

    private static TwoPayClient Client(string? secret = null)
    {
        Assert.SkipUnless(!string.IsNullOrEmpty(ApiKey) && !string.IsNullOrEmpty(ApiSecret), "Set TWOPAY_SANDBOX_API_KEY and TWOPAY_SANDBOX_API_SECRET to run against a sandbox");
        return new TwoPayClient(new TwoPayClientOptions { ApiKey = ApiKey!, ApiSecret = secret ?? ApiSecret!, BaseUrl = string.IsNullOrEmpty(BaseUrl) ? null : BaseUrl });
    }

    private static async Task<Network> BuyNetwork(TwoPayClient client) =>
        (await client.Rates.GetAsync()).BuyNetworks.First(Wallets.ContainsKey);

    private static string TxHashFor(Network network)
    {
        var hex = Convert.ToHexString(RandomNumberGenerator.GetBytes(32)).ToLowerInvariant();
        return network is Network.TRC20 or Network.TON ? hex : "0x" + hex;
    }

    private static async Task<Order> Place(TwoPayClient client, Network network, string suffix)
    {
        var quote = await client.Quotes.CreateAsync(QuoteRequest.ForBuy(50.00m, network));
        return await client.Orders.CreateAsync(OrderRequest.ForBuy(quote.Id, $"{Run}:{suffix}", Wallets[network]));
    }

    [Fact]
    public async Task IsTheSandbox()
    {
        using var client = Client();
        var rates = await client.Rates.GetAsync();
        Assert.Equal("sandbox", rates.LastResponse!.Environment);
        Assert.NotEmpty(rates.BuyNetworks);
        Assert.Contains((await client.Account.GetAsync()).Keys, k => k.Id == ApiKey);
    }

    [Fact]
    public async Task BuysQuoteOrderReplayPaymentNoticeSimulatedCompletion()
    {
        using var client = Client();
        var network = await BuyNetwork(client);
        var quote = await client.Quotes.CreateAsync(QuoteRequest.ForBuy(100.00m, network));
        var clientOrderId = $"{Run}:buy";
        var order = await client.Orders.CreateAsync(OrderRequest.ForBuy(quote.Id, clientOrderId, Wallets[network]));
        Assert.Equal(OrderStatus.PendingPayment, order.Status);
        Assert.Equal(Side.Buy, order.Side);
        var replay = await client.Orders.CreateAsync(OrderRequest.ForBuy(quote.Id, clientOrderId, Wallets[network]));
        Assert.Equal(order.Id, replay.Id);
        Assert.True(replay.LastResponse!.IdempotentReplayed);

        await client.Orders.SubmitPaymentAsync(clientOrderId, PaymentRequest.ForReference("FT " + Run));
        var done = await client.Sandbox.SimulateAsync(order.Id, SimulateRequest.Complete());
        Assert.Equal(OrderStatus.Completed, done.Status);
        Assert.NotNull(done.PayoutTxHash);
        Assert.Equal(OrderStatus.Completed, (await client.Orders.GetAsync(clientOrderId)).Status);
    }

    [Fact]
    public async Task SellsAndIsPaidForTheUsdtThatArrived()
    {
        using var client = Client();
        var networks = (await client.Rates.GetAsync()).SellNetworks.Where(n => n != Network.SOL).ToList();
        if (networks.Count == 0) return;
        var network = networks[0];
        var quote = await client.Quotes.CreateAsync(QuoteRequest.ForSell(60m, network));
        var order = await client.Orders.CreateAsync(OrderRequest.ForSell(quote.Id, $"{Run}:sell"));
        Assert.Equal("crypto_deposit", order.PaymentInstructions.Method);
        await client.Orders.SubmitPaymentAsync(order.Id, PaymentRequest.ForTxHash(TxHashFor(network)));
        var done = await client.Sandbox.SimulateAsync(order.Id, SimulateRequest.Complete(40m));
        Assert.Equal(OrderStatus.Completed, done.Status);
        Assert.True(done.Payout!.Adjusted);
    }

    [Fact]
    public async Task CancelsRejectsExpiresAndPagesThroughTheOrders()
    {
        using var client = Client();
        var network = await BuyNetwork(client);
        var a = await Place(client, network, "cancel");
        Assert.Equal(OrderStatus.Cancelled, (await client.Orders.CancelAsync(a.Id)).Status);
        var e = await Assert.ThrowsAsync<TwoPayApiException>(() => client.Orders.CancelAsync(a.Id));
        Assert.Equal(409, e.Status);
        Assert.Equal(ErrorCode.OrderNotCancellable, e.ErrorCode);

        var b = await Place(client, network, "reject");
        await client.Orders.SubmitPaymentAsync(b.Id, PaymentRequest.ForReference("FT reject"));
        Assert.Equal("Ödəyicinin adı uyğun gəlmir", (await client.Sandbox.SimulateAsync(b.Id, SimulateRequest.Reject("Ödəyicinin adı uyğun gəlmir"))).RejectionReason);

        var c = await Place(client, network, "expire");
        Assert.Equal(OrderStatus.Expired, (await client.Sandbox.SimulateAsync(c.Id, SimulateRequest.Expire())).Status);

        var mine = new List<string>();
        await foreach (var order in client.Orders.ListAllAsync(new ListOrdersOptions { Limit = 2 }))
        {
            if (order.ClientOrderId.StartsWith(Run + ":", StringComparison.Ordinal) && !order.ClientOrderId.EndsWith(":buy", StringComparison.Ordinal) && !order.ClientOrderId.EndsWith(":sell", StringComparison.Ordinal))
            {
                mine.Add(order.ClientOrderId);
            }
            if (mine.Count >= 3) break;
        }
        Assert.Equal(new[] { $"{Run}:expire", $"{Run}:reject", $"{Run}:cancel" }, mine);
    }

    [Fact]
    public async Task IsRefusedWithAWrongSecret()
    {
        using var wrong = Client("tps_wrong");
        var e = await Assert.ThrowsAsync<TwoPayApiException>(() => wrong.Rates.GetAsync());
        Assert.Equal(401, e.Status);
        Assert.Equal(ErrorCode.InvalidSignature, e.ErrorCode);
    }

    [Fact]
    public async Task ReportsTheWebhookTest()
    {
        using var client = Client();
        Assert.NotNull((await client.Webhooks.TestAsync()).LastResponse);
    }
}
