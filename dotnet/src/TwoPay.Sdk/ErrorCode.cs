using System.Runtime.Serialization;

namespace TwoPay.Sdk;

/// <summary>Stable error codes of the API (<c>ErrorCode</c> in the OpenAPI document).</summary>
public enum ErrorCode
{
    /// <summary>A code this version of the SDK does not know (see <see cref="TwoPayApiException.Code"/>).</summary>
    Unknown = 0,
#pragma warning disable CS1591 // The names say it; the API reference explains each code.
    [EnumMember(Value = "VALIDATION_ERROR")] ValidationError,
    [EnumMember(Value = "UNAUTHENTICATED")] Unauthenticated,
    [EnumMember(Value = "INVALID_SIGNATURE")] InvalidSignature,
    [EnumMember(Value = "FORBIDDEN")] Forbidden,
    [EnumMember(Value = "NOT_FOUND")] NotFound,
    [EnumMember(Value = "QUOTE_NOT_FOUND")] QuoteNotFound,
    [EnumMember(Value = "ORDER_NOT_FOUND")] OrderNotFound,
    [EnumMember(Value = "QUOTE_EXPIRED")] QuoteExpired,
    [EnumMember(Value = "QUOTE_ALREADY_USED")] QuoteAlreadyUsed,
    [EnumMember(Value = "IDEMPOTENCY_CONFLICT")] IdempotencyConflict,
    [EnumMember(Value = "ORDER_EXPIRED")] OrderExpired,
    [EnumMember(Value = "ORDER_NOT_AWAITING_PAYMENT")] OrderNotAwaitingPayment,
    [EnumMember(Value = "ORDER_NOT_REVIEWABLE")] OrderNotReviewable,
    [EnumMember(Value = "ORDER_NOT_CANCELLABLE")] OrderNotCancellable,
    [EnumMember(Value = "TX_ALREADY_USED")] TxAlreadyUsed,
    [EnumMember(Value = "AMOUNT_BUSY")] AmountBusy,
    [EnumMember(Value = "ORDERS_PAUSED")] OrdersPaused,
    [EnumMember(Value = "AMOUNT_OUT_OF_RANGE")] AmountOutOfRange,
    [EnumMember(Value = "LIMIT_EXCEEDED")] LimitExceeded,
    [EnumMember(Value = "UNSUPPORTED_ASSET")] UnsupportedAsset,
    [EnumMember(Value = "UNSUPPORTED_NETWORK")] UnsupportedNetwork,
    [EnumMember(Value = "INVALID_ADDRESS")] InvalidAddress,
    [EnumMember(Value = "RATE_LIMITED")] RateLimited,
    [EnumMember(Value = "INTERNAL_ERROR")] InternalError,
    [EnumMember(Value = "RATE_UNAVAILABLE")] RateUnavailable,
    [EnumMember(Value = "SERVICE_UNAVAILABLE")] ServiceUnavailable,
#pragma warning restore CS1591
}
