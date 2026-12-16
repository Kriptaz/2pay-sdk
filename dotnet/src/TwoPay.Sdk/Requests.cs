using System;
using System.Globalization;

namespace TwoPay.Sdk;

/// <summary>Body of <c>POST /v1/quotes</c>.</summary>
/// <param name="Side">Buy or sell.</param>
/// <param name="Amount">Buy: AZN to pay (up to 2 decimals). Sell: the stablecoin to send (up to 6). As text, e.g. <c>1700.00</c>.</param>
/// <param name="Network">The network.</param>
public sealed record QuoteRequest(Side Side, string Amount, Network Network)
{
    /// <summary>The stablecoin; null (left out of the request) is USDT.</summary>
    public Asset? Asset { get; init; }

    /// <summary>A buy of USDT for <paramref name="azn"/>.</summary>
    public static QuoteRequest ForBuy(decimal azn, Network network) => new(Side.Buy, azn.ToString(CultureInfo.InvariantCulture), network);

    /// <summary>A sale of <paramref name="usdt"/>.</summary>
    public static QuoteRequest ForSell(decimal usdt, Network network) => new(Side.Sell, usdt.ToString(CultureInfo.InvariantCulture), network);

    /// <summary>A buy of the stablecoin <paramref name="asset"/> for <paramref name="azn"/>.</summary>
    public static QuoteRequest ForBuy(Asset asset, decimal azn, Network network) => ForBuy(azn, network) with { Asset = Known(asset) };

    /// <summary>A sale of <paramref name="amount"/> of the stablecoin <paramref name="asset"/>.</summary>
    public static QuoteRequest ForSell(Asset asset, decimal amount, Network network) => ForSell(amount, network) with { Asset = Known(asset) };

    private static Asset Known(Asset asset) =>
        asset == Sdk.Asset.Unknown ? throw new ArgumentException("Unknown is not a stablecoin to ask for.", nameof(asset)) : asset;
}

/// <summary>Body of <c>POST /v1/orders</c>.</summary>
/// <param name="QuoteId">The quote's id.</param>
/// <param name="ClientOrderId">Your own id (1-64 of A-Z a-z 0-9 . _ : -): the same id with the same quote returns the same order.</param>
/// <param name="WalletAddress">For a buy: where the stablecoin goes. Null for a sell.</param>
public sealed record OrderRequest(string QuoteId, string ClientOrderId, string? WalletAddress = null)
{
    /// <summary>A buy, paid out to <paramref name="walletAddress"/>.</summary>
    public static OrderRequest ForBuy(string quoteId, string clientOrderId, string walletAddress) => new(quoteId, clientOrderId, walletAddress);

    /// <summary>A sale.</summary>
    public static OrderRequest ForSell(string quoteId, string clientOrderId) => new(quoteId, clientOrderId);
}

/// <summary>Body of <c>POST /v1/orders/{id}/payment</c>: one of the two.</summary>
public sealed record PaymentRequest
{
    private PaymentRequest(string? reference, string? txHash)
    {
        Reference = reference;
        TxHash = txHash;
    }

    /// <summary>A buy's bank transfer reference.</summary>
    public string? Reference { get; }

    /// <summary>A sale's transaction hash.</summary>
    public string? TxHash { get; }

    /// <summary>A buy: the reference of your bank transfer.</summary>
    public static PaymentRequest ForReference(string reference) => new(Required(reference, nameof(reference)), null);

    /// <summary>A sale: the hash of your stablecoin transfer.</summary>
    public static PaymentRequest ForTxHash(string txHash) => new(null, Required(txHash, nameof(txHash)));

    private static string Required(string value, string name) =>
        string.IsNullOrWhiteSpace(value) ? throw new ArgumentException($"{name} is required", name) : value;
}

/// <summary>Body of <c>POST /v1/sandbox/orders/{id}/simulate</c>.</summary>
public sealed record SimulateRequest
{
    private SimulateRequest(SimulateAction action, string? reason = null, string? usdtReceived = null)
    {
        Action = action;
        Reason = reason;
        UsdtReceived = usdtReceived;
    }

    /// <summary>What to do.</summary>
    public SimulateAction Action { get; }

    /// <summary>For <c>reject</c>: the reason shown on the order.</summary>
    public string? Reason { get; }

    /// <summary>For <c>complete</c> on a sell: the USDT that "arrived".</summary>
    public string? UsdtReceived { get; }

    /// <summary>Completes a <c>payment_submitted</c> order now.</summary>
    public static SimulateRequest Complete() => new(SimulateAction.Complete);

    /// <summary>Completes a sell as if <paramref name="usdtReceived"/> USDT arrived (under- or overpaid).</summary>
    public static SimulateRequest Complete(decimal usdtReceived) =>
        new(SimulateAction.Complete, usdtReceived: usdtReceived.ToString(CultureInfo.InvariantCulture));

    /// <summary>Rejects a <c>payment_submitted</c> order.</summary>
    public static SimulateRequest Reject(string? reason = null) => new(SimulateAction.Reject, reason);

    /// <summary>Expires a <c>pending_payment</c> order.</summary>
    public static SimulateRequest Expire() => new(SimulateAction.Expire);

    /// <summary>Pauses 2Pay's deposit address on a sell order's network, for your company.</summary>
    public static SimulateRequest PauseDeposit() => new(SimulateAction.PauseDeposit);

    /// <summary>Resumes it.</summary>
    public static SimulateRequest ResumeDeposit() => new(SimulateAction.ResumeDeposit);
}

/// <summary>Filters and paging of <c>GET /v1/orders</c>.</summary>
public sealed record ListOrdersOptions
{
    /// <summary>Only orders in this status.</summary>
    public OrderStatus? Status { get; init; }

    /// <summary>1-100 (the API's default is 50).</summary>
    public int? Limit { get; init; }

    /// <summary>The previous page's <see cref="OrderPage.NextCursor"/>.</summary>
    public string? Cursor { get; init; }
}

/// <summary>Per-call settings that override the client's.</summary>
public sealed record RequestOptions
{
    private readonly TimeSpan? _timeout;
    private readonly int? _maxRetries;

    /// <summary>The time each attempt may take.</summary>
    public TimeSpan? Timeout
    {
        get => _timeout;
        init => _timeout = value is { } t && t <= TimeSpan.Zero ? throw new ArgumentOutOfRangeException(nameof(Timeout), "must be positive") : value;
    }

    /// <summary>Extra attempts after a failure that is safe to retry (0 to 10).</summary>
    public int? MaxRetries
    {
        get => _maxRetries;
        init => _maxRetries = value is < 0 or > 10 ? throw new ArgumentOutOfRangeException(nameof(MaxRetries), "must be from 0 to 10") : value;
    }
}
