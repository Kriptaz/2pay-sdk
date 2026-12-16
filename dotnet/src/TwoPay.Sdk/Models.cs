using System;
using System.Collections.Generic;
using System.Runtime.Serialization;
using System.Text.Json.Serialization;

namespace TwoPay.Sdk;

#pragma warning disable CS1591 // Members named as the API's fields; openapi/openapi.yaml and app.2pay.az/docs describe each.

/// <summary>
/// A stablecoin 2Pay trades: USDT (Tether), open to every company, and USDC (Circle, not on TRC20,
/// TON or MANTLE), once 2Pay opens it to yours. <see cref="Rates.Assets"/> lists the ones you can trade now.
/// </summary>
public enum Asset
{
    /// <summary>A stablecoin this version of the SDK does not know.</summary>
    Unknown = 0,
    [EnumMember(Value = "USDT")] USDT,
    [EnumMember(Value = "USDC")] USDC,
}

/// <summary>A network (USDC is not on TRC20, TON or MANTLE).</summary>
public enum Network
{
    /// <summary>A network this version of the SDK does not know.</summary>
    Unknown = 0,
    [EnumMember(Value = "TRC20")] TRC20,
    [EnumMember(Value = "BEP20")] BEP20,
    [EnumMember(Value = "SOL")] SOL,
    [EnumMember(Value = "ARBITRUM")] ARBITRUM,
    [EnumMember(Value = "AVAXC")] AVAXC,
    [EnumMember(Value = "TON")] TON,
    [EnumMember(Value = "ERC20")] ERC20,
    [EnumMember(Value = "MANTLE")] MANTLE,
}

/// <summary>Buy a stablecoin for AZN, or sell it for AZN.</summary>
public enum Side
{
    /// <summary>A side this version of the SDK does not know.</summary>
    Unknown = 0,
    [EnumMember(Value = "buy")] Buy,
    [EnumMember(Value = "sell")] Sell,
}

/// <summary>
/// <c>pending_payment</c> → <c>payment_submitted</c> → <c>completed</c> | <c>rejected</c>;
/// <c>pending_payment</c> → <c>expired</c> | <c>cancelled</c>.
/// </summary>
public enum OrderStatus
{
    /// <summary>A status this version of the SDK does not know.</summary>
    Unknown = 0,
    [EnumMember(Value = "pending_payment")] PendingPayment,
    [EnumMember(Value = "payment_submitted")] PaymentSubmitted,
    [EnumMember(Value = "completed")] Completed,
    [EnumMember(Value = "rejected")] Rejected,
    [EnumMember(Value = "expired")] Expired,
    [EnumMember(Value = "cancelled")] Cancelled,
}

/// <summary>The API's two currencies.</summary>
public enum Currency
{
    /// <summary>A currency this version of the SDK does not know.</summary>
    Unknown = 0,
    [EnumMember(Value = "AZN")] AZN,
    [EnumMember(Value = "USDT")] USDT,
    [EnumMember(Value = "USDC")] USDC,
}

/// <summary>What the sandbox simulator does to an order.</summary>
public enum SimulateAction
{
    /// <summary>Not an action; never sent.</summary>
    Unknown = 0,
    [EnumMember(Value = "complete")] Complete,
    [EnumMember(Value = "reject")] Reject,
    [EnumMember(Value = "expire")] Expire,
    [EnumMember(Value = "pause_deposit")] PauseDeposit,
    [EnumMember(Value = "resume_deposit")] ResumeDeposit,
}

/// <summary>Set on an <c>order.updated</c> event when a sell order's deposit address was paused or resumed.</summary>
public enum WebhookChange
{
    /// <summary>A change this version of the SDK does not know.</summary>
    Unknown = 0,
    [EnumMember(Value = "deposit_paused")] DepositPaused,
    [EnumMember(Value = "deposit_resumed")] DepositResumed,
}

/// <summary>Extensions of <see cref="OrderStatus"/>.</summary>
public static class OrderStatusExtensions
{
    /// <summary>Whether an order never leaves this status.</summary>
    public static bool IsFinal(this OrderStatus status) =>
        status is OrderStatus.Completed or OrderStatus.Rejected or OrderStatus.Expired or OrderStatus.Cancelled;
}

/// <summary>Details of the HTTP answer a result came from. Not part of the result's JSON.</summary>
/// <param name="Status">HTTP status.</param>
/// <param name="RequestId"><c>X-Request-Id</c>: quote it to 2Pay support.</param>
/// <param name="Environment"><c>X-2Pay-Environment</c>: <c>live</c> or <c>sandbox</c>.</param>
/// <param name="IdempotentReplayed">For <c>createOrder</c>: the order existed and was returned again.</param>
public sealed record ResponseInfo(int Status, string? RequestId, string? Environment, bool IdempotentReplayed);

/// <summary>A result of an API call.</summary>
public abstract class ApiResource
{
    /// <summary>The HTTP answer this result came from.</summary>
    [JsonIgnore]
    public ResponseInfo? LastResponse { get; internal set; }
}

/// <summary>An amount: AZN with 2 decimals, a stablecoin (USDT, USDC) with 6.</summary>
public sealed class Money
{
    public decimal Amount { get; init; }
    public Currency Currency { get; init; }

    /// <inheritdoc />
    public override string ToString() => $"{Amount.ToString(System.Globalization.CultureInfo.InvariantCulture)} {Currency}";
}

public sealed class Fees
{
    /// <summary>The network fee, in the order's stablecoin.</summary>
    public Money Network { get; init; } = new();

    /// <summary>2Pay's fee as a fraction, e.g. 0.015.</summary>
    public decimal PlatformRate { get; init; }
}

public sealed class SideRates
{
    public decimal Rate { get; init; }
    public decimal PlatformRate { get; init; }

    /// <summary>The fee in the stablecoin per network, keyed by the network's API value (e.g. <c>TRC20</c>).</summary>
    public IReadOnlyDictionary<string, decimal> NetworkFees { get; init; } = new Dictionary<string, decimal>();

    /// <summary>Smallest order in the stablecoin: for a buy what is received after fees, for a sell what is sent.</summary>
    public decimal MinAmount { get; init; }

    /// <summary>The older name of <see cref="MinAmount"/>, the same value.</summary>
    public decimal MinUsdt { get; init; }

    /// <summary>The fee on one network, or null.</summary>
    public decimal? NetworkFee(Network network) =>
        NetworkFees.TryGetValue(network.ToApiValue(), out var fee) ? fee : null;
}

/// <summary>One stablecoin's prices and the networks open for it now (an entry of <see cref="Rates.Assets"/>).</summary>
public sealed class AssetRates
{
    public Asset Asset { get; init; }
    public SideRates Buy { get; init; } = new();
    public SideRates Sell { get; init; } = new();
    public IReadOnlyList<Network> BuyNetworks { get; init; } = Array.Empty<Network>();
    public IReadOnlyList<Network> SellNetworks { get; init; } = Array.Empty<Network>();
}

/// <summary>
/// Current rates: the top-level prices and networks are USDT's; <see cref="Assets"/> lists every
/// stablecoin you can trade now, USDT first.
/// </summary>
public sealed class Rates : ApiResource
{
    /// <summary><see cref="Asset.USDT"/>: the top-level prices are USDT's.</summary>
    public Asset Asset { get; init; } = Asset.USDT;
    public SideRates Buy { get; init; } = new();
    public SideRates Sell { get; init; } = new();
    public IReadOnlyList<Network> BuyNetworks { get; init; } = Array.Empty<Network>();
    public IReadOnlyList<Network> SellNetworks { get; init; } = Array.Empty<Network>();

    /// <summary>Every stablecoin you can trade now, USDT first, each with its own prices and networks.</summary>
    public IReadOnlyList<AssetRates> Assets { get; init; } = Array.Empty<AssetRates>();

    /// <summary>One stablecoin's prices and networks, or null when you can't trade it now.</summary>
    public AssetRates? FindAsset(Asset asset)
    {
        foreach (var a in Assets)
        {
            if (a.Asset == asset) return a;
        }
        return null;
    }
    public bool OrdersPaused { get; init; }
    public DateTimeOffset FetchedAt { get; init; }
}

/// <summary>A price locked for 5 minutes, good for one order.</summary>
public sealed class Quote : ApiResource
{
    public string Id { get; init; } = "";
    public Side Side { get; init; }

    /// <summary>The stablecoin bought or sold.</summary>
    public Asset Asset { get; init; } = Asset.USDT;
    public Network Network { get; init; }
    public Money Send { get; init; } = new();
    public Money Receive { get; init; } = new();
    public decimal Rate { get; init; }
    public Fees Fees { get; init; } = new();
    public DateTimeOffset ExpiresAt { get; init; }
}

/// <summary>How to pay for an order: a bank transfer (buy) or a stablecoin deposit (sell).</summary>
public sealed class PaymentInstructions
{
    /// <summary><c>bank_transfer</c> or <c>crypto_deposit</c>.</summary>
    public string Method { get; init; } = "";

    public Money Amount { get; init; } = new();
    public string? BankAccount { get; init; }
    public string? Reference { get; init; }
    public Network? Network { get; init; }
    public string? Address { get; init; }

    /// <summary>True while 2Pay's deposit address on this network is paused: do not send then.</summary>
    public bool? Paused { get; init; }
}

/// <summary>What a completed sale paid out, for the stablecoin that arrived.</summary>
public sealed class Payout
{
    public Money Amount { get; init; } = new();

    /// <summary>The stablecoin that amount was paid for (USDC too, under this name; its currency says which).</summary>
    public Money Usdt { get; init; } = new();

    /// <summary>Whether the amount differs from the quote's because a different amount of the stablecoin arrived.</summary>
    public bool Adjusted { get; init; }
}

/// <summary>An order of yours.</summary>
public sealed class Order : ApiResource
{
    public string Id { get; init; } = "";
    public string Reference { get; init; } = "";
    public string ClientOrderId { get; init; } = "";
    public Side Side { get; init; }
    public OrderStatus Status { get; init; }

    /// <summary>The stablecoin bought or sold.</summary>
    public Asset Asset { get; init; } = Asset.USDT;
    public Network Network { get; init; }
    public string? WalletAddress { get; init; }
    public Money Send { get; init; } = new();
    public Money Receive { get; init; } = new();
    public decimal Rate { get; init; }
    public Fees Fees { get; init; } = new();
    public PaymentInstructions PaymentInstructions { get; init; } = new();
    public string? PaymentReference { get; init; }
    public string? DepositTxHash { get; init; }
    public string? PayoutTxHash { get; init; }
    public Payout? Payout { get; init; }
    public string? RejectionReason { get; init; }
    public DateTimeOffset PaymentDeadline { get; init; }
    public DateTimeOffset CreatedAt { get; init; }
    public DateTimeOffset UpdatedAt { get; init; }
}

/// <summary>A page of orders, newest first.</summary>
public sealed class OrderPage : ApiResource
{
    public IReadOnlyList<Order> Data { get; init; } = Array.Empty<Order>();

    /// <summary>Pass it as <see cref="ListOrdersOptions.Cursor"/> for the next page; null on the last.</summary>
    public string? NextCursor { get; init; }
}

public sealed class ApiKey
{
    public string Id { get; init; } = "";
    public string Label { get; init; } = "";
    public IReadOnlyList<string> AllowedIps { get; init; } = Array.Empty<string>();
    public DateTimeOffset CreatedAt { get; init; }
    public DateTimeOffset? LastUsedAt { get; init; }
    public DateTimeOffset? RevokedAt { get; init; }
}

/// <summary>Your company as 2Pay has it on file.</summary>
public sealed class Account : ApiResource
{
    public string Id { get; init; } = "";
    public string Name { get; init; } = "";
    public string Status { get; init; } = "";
    public string? PayoutAccount { get; init; }
    public decimal MaxOrderAzn { get; init; }
    public decimal DailyLimitAzn { get; init; }
    public string? WebhookUrl { get; init; }
    public DateTimeOffset CreatedAt { get; init; }
    public string? Kind { get; init; }
    public string? TaxId { get; init; }
    public string? ContactEmail { get; init; }
    public IReadOnlyList<ApiKey> Keys { get; init; } = Array.Empty<ApiKey>();
}

/// <summary>The outcome of <c>POST /v1/webhooks/test</c>.</summary>
public sealed class WebhookTestResult : ApiResource
{
    public bool Delivered { get; init; }

    /// <summary>Your endpoint's HTTP status, or null when there was no answer.</summary>
    public int? Status { get; init; }

    public string? Error { get; init; }
}

/// <summary>A webhook event: <c>order.updated</c>, or <c>ping</c> from a webhook test.</summary>
public sealed class WebhookEvent
{
    /// <summary>The <c>order.updated</c> event type.</summary>
    public const string OrderUpdated = "order.updated";

    /// <summary>The <c>ping</c> event type.</summary>
    public const string Ping = "ping";

    /// <summary><c>evt_&lt;n&gt;</c>, or <c>evt_test_&lt;hex&gt;</c> for a ping: deduplicate on it.</summary>
    public string Id { get; init; } = "";

    /// <summary><see cref="OrderUpdated"/> or <see cref="Ping"/>.</summary>
    public string Type { get; init; } = "";

    public DateTimeOffset CreatedAt { get; init; }
    public WebhookEventData Data { get; init; } = new();

    /// <summary>Whether this is an <c>order.updated</c> event.</summary>
    [JsonIgnore]
    public bool IsOrderUpdated => Type == OrderUpdated;

    /// <summary>Whether this is a <c>ping</c>.</summary>
    [JsonIgnore]
    public bool IsPing => Type == Ping;
}

/// <summary><c>order.updated</c>: the status and the order, and the change on a pause event. <c>ping</c>: empty.</summary>
public sealed class WebhookEventData
{
    public OrderStatus? Status { get; init; }
    public Order? Order { get; init; }
    public WebhookChange? Change { get; init; }
}
