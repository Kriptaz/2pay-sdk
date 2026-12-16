// The README's examples, compiled against the packed package. Nothing here runs.
using TwoPay.Sdk;

if (args.Length > 0 && args[0] == "never")
{
    await Examples.QuickStart();
}

var builder = WebApplication.CreateBuilder(args);
builder.Services.AddSingleton(_ => new TwoPayClient(new TwoPayClientOptions
{
    ApiKey = builder.Configuration["TwoPay:ApiKey"]!,
    ApiSecret = builder.Configuration["TwoPay:ApiSecret"]!,
}));
var app = builder.Build();
var webhookSecret = builder.Configuration["TwoPay:WebhookSecret"]!;

app.MapPost("/webhooks/2pay", async (HttpRequest request) =>
{
    using var buffer = new MemoryStream();
    await request.Body.CopyToAsync(buffer);
    WebhookEvent evt;
    try
    {
        evt = TwoPayWebhooks.Verify(buffer.ToArray(), name => request.Headers[name], webhookSecret);
    }
    catch (TwoPayWebhookException e)
    {
        return Results.BadRequest(e.Reason.ToString());
    }
    if (evt.IsOrderUpdated)
    {
        var order = evt.Data.Order!;
        Console.WriteLine($"{order.ClientOrderId} {evt.Data.Status} {evt.Data.Change}");
    }
    return Results.NoContent();
});

internal static class Examples
{
    public static async Task QuickStart()
    {
        using var twopay = new TwoPayClient(
            Environment.GetEnvironmentVariable("TWOPAY_API_KEY")!,
            Environment.GetEnvironmentVariable("TWOPAY_API_SECRET")!);

        var rates = await twopay.Rates.GetAsync();
        Console.WriteLine($"{rates.Buy.Rate} {string.Join(",", rates.BuyNetworks)} {rates.OrdersPaused}");
        var quote = await twopay.Quotes.CreateAsync(QuoteRequest.ForBuy(1700.00m, Network.TRC20));
        var order = await twopay.Orders.CreateAsync(
            OrderRequest.ForBuy(quote.Id, "inv-20261215-0042", "TQeQCrrsKMjjGHopKt2rGajrLTMzNJFRYw"));
        var pay = order.PaymentInstructions;
        Console.WriteLine(pay.BankAccount);
        await twopay.Orders.SubmitPaymentAsync(order.Id, PaymentRequest.ForReference("FT2610150042"));
        var latest = await twopay.Orders.GetAsync("inv-20261215-0042");
        Console.WriteLine(latest.Status);

        var usdc = rates.FindAsset(Asset.USDC);
        if (usdc is not null && usdc.BuyNetworks.Contains(Network.BEP20))
        {
            var q = await twopay.Quotes.CreateAsync(QuoteRequest.ForBuy(Asset.USDC, 1700.00m, Network.BEP20));
            Console.WriteLine($"{q.Asset} {q.Receive.Currency}");
        }

        var ct = CancellationToken.None;
        await foreach (var o in twopay.Orders.ListAllAsync(new ListOrdersOptions { Status = OrderStatus.Completed }, cancellationToken: ct))
        {
            Console.WriteLine($"{o.Reference} {o.Receive.Amount}");
        }

        try
        {
            await twopay.Orders.CreateAsync(OrderRequest.ForBuy(quote.Id, "inv-1", "T"));
        }
        catch (TwoPayApiException e)
        {
            switch (e.ErrorCode)
            {
                case ErrorCode.QuoteExpired: break;
                case ErrorCode.InvalidAddress: break;
                case ErrorCode.LimitExceeded: break;
                case ErrorCode.OrdersPaused: break;
                default: Console.WriteLine($"{e.Status} {e.Code} {e.Message} {e.RequestId}"); break;
            }
        }
        catch (TwoPayConnectionException e)
        {
            Console.WriteLine(e.TimedOut);
        }

        using var tuned = new TwoPayClient(new TwoPayClientOptions { ApiKey = "tp_test_x", ApiSecret = "s", MaxRetries = 3, Timeout = TimeSpan.FromSeconds(15) });
        await tuned.Orders.GetAsync("id", new RequestOptions { Timeout = TimeSpan.FromSeconds(5), MaxRetries = 0 }, ct);

        using var sandbox = new TwoPayClient("tp_test_…", "tps_…");
        await sandbox.Sandbox.SimulateAsync("o", SimulateRequest.Complete());
        await sandbox.Sandbox.SimulateAsync("o", SimulateRequest.Reject("Name does not match"));
        await sandbox.Sandbox.SimulateAsync("s", SimulateRequest.Complete(500m));
        await sandbox.Sandbox.SimulateAsync("s", SimulateRequest.PauseDeposit());

        var headers = TwoPaySigning.SignedHeaders("tp_test_x", "s", DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), "GET", "/v1/rates", default);
        Console.WriteLine(headers["X-Signature"]);
    }
}
