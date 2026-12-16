using System.Reflection;
using System.Text.Json;
using System.Text.Json.Serialization;
using Xunit;
using YamlDotNet.Serialization;

namespace TwoPay.Sdk.Tests;

/// <summary>
/// Ties the SDK to the API's own specification, openapi/openapi.yaml: the version
/// it was written for, every operation (method and path, and that the SDK's call sends it there),
/// every enum (error codes, networks, statuses, sandbox actions) and the fields of every type, with
/// their nullability. A change to the API fails here until the SDK follows it.
/// </summary>
public sealed class ContractTests : IAsyncLifetime
{
    private static readonly JsonElement Spec = Load();
    private static readonly JsonElement Schemas = Spec.GetProperty("components").GetProperty("schemas");

    private static JsonElement Load()
    {
        var yaml = new DeserializerBuilder().Build().Deserialize<object>(File.ReadAllText(Repo.OpenApiPath));
        var json = new SerializerBuilder().JsonCompatible().Build().Serialize(yaml);
        return JsonDocument.Parse(json).RootElement;
    }

    private static List<string> Strings(JsonElement array) => array.EnumerateArray().Select(e => e.GetString()!).ToList();

    private static JsonElement Path(JsonElement e, params string[] names) => names.Aggregate(e, (current, name) => current.GetProperty(name));

    [Fact]
    public void IsWrittenForTheApisCurrentVersion()
    {
        Assert.Equal(SdkInfo.ApiVersion, Path(Spec, "info", "version").GetString());
        var csproj = File.ReadAllText(System.IO.Path.Combine(Repo.Root, "dotnet", "src", "TwoPay.Sdk", "TwoPay.Sdk.csproj"));
        Assert.Contains($"<Version>{SdkInfo.SdkVersion}</Version>", csproj);
        Assert.Equal(SdkInfo.SdkVersion, typeof(TwoPayClient).Assembly.GetName().Version!.ToString(3));
    }

    [Fact]
    public void HasEveryOperationAtItsMethodAndPath()
    {
        var expected = new SortedDictionary<string, string>(StringComparer.Ordinal);
        foreach (var path in Spec.GetProperty("paths").EnumerateObject())
        {
            foreach (var op in path.Value.EnumerateObject())
            {
                if (op.Name is not ("get" or "post" or "put" or "patch" or "delete")) continue;
                expected[op.Value.GetProperty("operationId").GetString()!] = $"{op.Name.ToUpperInvariant()} {path.Name}";
            }
        }
        var actual = new SortedDictionary<string, string>(Operations.All.ToDictionary(o => o.OperationId, o => $"{o.Method} {o.Path}"), StringComparer.Ordinal);
        Assert.Equal(expected, actual);
        // Reads may be repeated after an unknown outcome; of the writes only the idempotent order.
        foreach (var op in Operations.All) Assert.Equal(op.Method == "GET" || op.OperationId == "createOrder", op.RetrySafe);
    }

    [Fact]
    public void HasTheApisEnums()
    {
        Assert.Equal(Strings(Path(Schemas, "ErrorCode", "enum")), EnumValues.All<ErrorCode>());
        Assert.Equal(Strings(Path(Schemas, "Asset", "enum")), EnumValues.All<Asset>());
        Assert.Equal(Strings(Path(Schemas, "Network", "enum")), EnumValues.All<Network>());
        Assert.Equal(Strings(Path(Schemas, "Status", "enum")), EnumValues.All<OrderStatus>());
        Assert.Equal(Strings(Path(Schemas, "Side", "enum")), EnumValues.All<Side>());
        Assert.Equal(Strings(Path(Schemas, "Money", "properties", "currency", "enum")), EnumValues.All<Currency>());
        Assert.Equal(Strings(Path(Schemas, "SimulateInput", "properties", "action", "enum")), EnumValues.All<SimulateAction>());
        Assert.Equal(Strings(Path(Schemas, "WebhookEvent", "properties", "data", "properties", "change", "enum")), EnumValues.All<WebhookChange>());
        Assert.Equal(Strings(Path(Schemas, "WebhookEvent", "properties", "type", "enum")), new[] { WebhookEvent.OrderUpdated, WebhookEvent.Ping });
    }

    public static TheoryData<string, Type> Models() => new()
    {
        { "Money", typeof(Money) },
        { "Fees", typeof(Fees) },
        { "SideRates", typeof(SideRates) },
        { "AssetRates", typeof(AssetRates) },
        { "Rates", typeof(Rates) },
        { "QuoteInput", typeof(QuoteRequest) },
        { "Quote", typeof(Quote) },
        { "OrderInput", typeof(OrderRequest) },
        { "PaymentInput", typeof(PaymentRequest) },
        { "SimulateInput", typeof(SimulateRequest) },
        { "PaymentInstructions", typeof(PaymentInstructions) },
        { "Order", typeof(Order) },
        { "Payout", typeof(Payout) },
        { "ApiKey", typeof(ApiKey) },
        { "Account", typeof(Account) },
        { "WebhookTestResult", typeof(WebhookTestResult) },
        { "WebhookEvent", typeof(WebhookEvent) },
    };

    [Theory]
    [MemberData(nameof(Models))]
    public void TypesEachSchemaWithItsFieldsNullableWhereTheApiMaySendNull(string schema, Type type) =>
        CheckFields(Schemas.GetProperty(schema), type);

    [Fact]
    public void TypesTheWebhookEventsData() =>
        CheckFields(Path(Schemas, "WebhookEvent", "properties", "data"), typeof(WebhookEventData));

    private static void CheckFields(JsonElement schema, Type type)
    {
        var required = schema.TryGetProperty("required", out var r) ? Strings(r) : new List<string>();
        var expected = schema.GetProperty("properties").EnumerateObject().ToDictionary(
            p => p.Name,
            p => !required.Contains(p.Name) || AllowsNull(p.Value));
        var nullability = new NullabilityInfoContext();
        var actual = type.GetProperties(BindingFlags.Public | BindingFlags.Instance | BindingFlags.DeclaredOnly)
            .Where(p => p.GetCustomAttribute<JsonIgnoreAttribute>() is null)
            .ToDictionary(p => JsonNamingPolicy.CamelCase.ConvertName(p.Name), p => nullability.Create(p).ReadState == NullabilityState.Nullable);
        Assert.Equal(new SortedDictionary<string, bool>(expected, StringComparer.Ordinal), new SortedDictionary<string, bool>(actual, StringComparer.Ordinal));
    }

    private static bool AllowsNull(JsonElement property)
    {
        if (property.TryGetProperty("type", out var t) && t.ValueKind == JsonValueKind.Array && Strings(t).Contains("null")) return true;
        foreach (var key in new[] { "oneOf", "anyOf" })
        {
            if (property.TryGetProperty(key, out var options) && options.EnumerateArray().Any(o => o.TryGetProperty("type", out var ot) && ot.GetString() == "null")) return true;
        }
        return false;
    }

    // Each SDK call goes to its operation's method and path, with a body exactly when the API takes one.

    private MockApi _api = null!;
    private TwoPayClient _client = null!;

    public async ValueTask InitializeAsync()
    {
        _api = await MockApi.StartAsync();
        _client = new TwoPayClient(new TwoPayClientOptions { ApiKey = _api.ApiKey, ApiSecret = _api.ApiSecret, BaseUrl = _api.Url, MaxRetries = 0 });
    }

    public async ValueTask DisposeAsync()
    {
        _client.Dispose();
        await _api.DisposeAsync();
    }

    public static TheoryData<string> OperationIds() => new(Operations.All.Select(o => o.OperationId));

    private static Task Call(TwoPayClient c, string operationId) => operationId switch
    {
        "getRates" => c.Rates.GetAsync(),
        "createQuote" => c.Quotes.CreateAsync(QuoteRequest.ForBuy(100.00m, Network.TRC20)),
        "createOrder" => c.Orders.CreateAsync(OrderRequest.ForBuy("3c8f5e2a-91d4-4b6e-a7f0-5d2e8c1b9a46", "c-1", "T")),
        "listOrders" => c.Orders.ListAsync(),
        "getOrder" => c.Orders.GetAsync("ord-1"),
        "submitPayment" => c.Orders.SubmitPaymentAsync("ord-1", PaymentRequest.ForReference("FT-1")),
        "cancelOrder" => c.Orders.CancelAsync("ord-1"),
        "getAccount" => c.Account.GetAsync(),
        "testWebhook" => c.Webhooks.TestAsync(),
        "simulateOrder" => c.Sandbox.SimulateAsync("ord-1", SimulateRequest.Expire()),
        "getOpenApi" => c.GetOpenApiAsync(),
        _ => throw new ArgumentOutOfRangeException(nameof(operationId), operationId, "no call for this operation"),
    };

    [Theory]
    [MemberData(nameof(OperationIds))]
    public async Task EachCallGoesToItsMethodAndPath(string operationId)
    {
        var op = Operations.All.Single(o => o.OperationId == operationId);
        try
        {
            await Call(_client, operationId);
        }
        catch (TwoPayApiException)
        {
            // 404 for an order that does not exist is fine: the request is what is checked.
        }
        var sent = Assert.Single(_api.Requests);
        Assert.Equal($"{op.Method} {op.Path.Replace("{id}", "ord-1", StringComparison.Ordinal)}", $"{sent.Method} {sent.Url}");
        var takesBody = operationId is "createQuote" or "createOrder" or "submitPayment" or "simulateOrder";
        Assert.Equal(takesBody, sent.Body.Length > 0);
        if (takesBody) Assert.StartsWith("application/json", sent.Header("content-type"));
    }
}
