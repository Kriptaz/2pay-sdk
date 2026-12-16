using System.Collections.Generic;

namespace TwoPay.Sdk;

/// <summary>One operation of the API, by its OpenAPI <c>operationId</c>.</summary>
/// <param name="OperationId">E.g. <c>createOrder</c>.</param>
/// <param name="Method"><c>GET</c> or <c>POST</c>.</param>
/// <param name="Path">E.g. <c>/v1/orders/{id}</c>.</param>
/// <param name="RetrySafe">Whether it may be sent again after a failure that leaves its outcome unknown:
/// reads, and <c>createOrder</c>, which is idempotent on <c>clientOrderId</c>.</param>
public sealed record OperationInfo(string OperationId, string Method, string Path, bool RetrySafe);

/// <summary>Every operation of the API.</summary>
public static class Operations
{
    /// <summary><c>GET /v1/rates</c>.</summary>
    public static readonly OperationInfo GetRates = new("getRates", "GET", "/v1/rates", true);

    /// <summary><c>POST /v1/quotes</c>.</summary>
    public static readonly OperationInfo CreateQuote = new("createQuote", "POST", "/v1/quotes", false);

    /// <summary><c>POST /v1/orders</c>.</summary>
    public static readonly OperationInfo CreateOrder = new("createOrder", "POST", "/v1/orders", true);

    /// <summary><c>GET /v1/orders</c>.</summary>
    public static readonly OperationInfo ListOrders = new("listOrders", "GET", "/v1/orders", true);

    /// <summary><c>GET /v1/orders/{id}</c>.</summary>
    public static readonly OperationInfo GetOrder = new("getOrder", "GET", "/v1/orders/{id}", true);

    /// <summary><c>POST /v1/orders/{id}/payment</c>.</summary>
    public static readonly OperationInfo SubmitPayment = new("submitPayment", "POST", "/v1/orders/{id}/payment", false);

    /// <summary><c>POST /v1/orders/{id}/cancel</c>.</summary>
    public static readonly OperationInfo CancelOrder = new("cancelOrder", "POST", "/v1/orders/{id}/cancel", false);

    /// <summary><c>GET /v1/account</c>.</summary>
    public static readonly OperationInfo GetAccount = new("getAccount", "GET", "/v1/account", true);

    /// <summary><c>POST /v1/webhooks/test</c>.</summary>
    public static readonly OperationInfo TestWebhook = new("testWebhook", "POST", "/v1/webhooks/test", false);

    /// <summary><c>POST /v1/sandbox/orders/{id}/simulate</c> (sandbox only).</summary>
    public static readonly OperationInfo SimulateOrder = new("simulateOrder", "POST", "/v1/sandbox/orders/{id}/simulate", false);

    /// <summary><c>GET /v1/openapi.yaml</c> (not signed).</summary>
    public static readonly OperationInfo GetOpenApi = new("getOpenApi", "GET", "/v1/openapi.yaml", true);

    /// <summary>All of them.</summary>
    public static IReadOnlyList<OperationInfo> All { get; } = new[]
    {
        GetRates, CreateQuote, CreateOrder, ListOrders, GetOrder, SubmitPayment, CancelOrder, GetAccount, TestWebhook, SimulateOrder, GetOpenApi,
    };
}
