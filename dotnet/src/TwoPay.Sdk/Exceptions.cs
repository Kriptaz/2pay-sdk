using System;

namespace TwoPay.Sdk;

/// <summary>Base of every exception the SDK throws about the API.</summary>
public class TwoPayException : Exception
{
    /// <summary>An exception with a message.</summary>
    public TwoPayException(string message) : base(message) { }

    /// <summary>An exception with a message and its cause.</summary>
    public TwoPayException(string message, Exception? inner) : base(message, inner) { }
}

/// <summary>
/// The API answered with an error: <c>{"error": {"code", "message"}}</c>, or an HTTP error without the API's JSON.
/// </summary>
public sealed class TwoPayApiException : TwoPayException
{
    /// <summary>An API error.</summary>
    public TwoPayApiException(int status, string code, string message, string? requestId, string? environment)
        : base(message)
    {
        Status = status;
        Code = code;
        ErrorCode = EnumValues.Parse<ErrorCode>(code);
        RequestId = requestId;
        Environment = environment;
    }

    /// <summary>The HTTP status, e.g. 409.</summary>
    public int Status { get; }

    /// <summary>The API's code as text, e.g. <c>QUOTE_EXPIRED</c>, or <c>HTTP_502</c> for an answer that is not the API's JSON.</summary>
    public string Code { get; }

    /// <summary>The code as an enum; <see cref="ErrorCode.Unknown"/> for one this SDK does not know.</summary>
    public ErrorCode ErrorCode { get; }

    /// <summary><c>X-Request-Id</c>: quote it to 2Pay support.</summary>
    public string? RequestId { get; }

    /// <summary><c>X-2Pay-Environment</c>: <c>live</c> or <c>sandbox</c>.</summary>
    public string? Environment { get; }
}

/// <summary>No answer from the API: the connection failed or the attempt timed out.</summary>
public sealed class TwoPayConnectionException : TwoPayException
{
    /// <summary>A connection failure.</summary>
    public TwoPayConnectionException(string message, Exception? inner, bool timedOut) : base(message, inner)
    {
        TimedOut = timedOut;
    }

    /// <summary>Whether the attempt ran out of time (the request may have arrived).</summary>
    public bool TimedOut { get; }
}

/// <summary>Why a webhook delivery was refused.</summary>
public enum WebhookFailure
{
    /// <summary><c>X-2Pay-Timestamp</c> or <c>X-2Pay-Signature</c> is missing.</summary>
    MissingHeader,

    /// <summary>The signature does not match the body and secret.</summary>
    InvalidSignature,

    /// <summary>The timestamp is not a time, or too far from now.</summary>
    TimestampOutOfRange,

    /// <summary>The signed body is not a 2Pay event.</summary>
    InvalidBody,
}

/// <summary>A webhook delivery that failed verification: answer it with 400.</summary>
public sealed class TwoPayWebhookException : TwoPayException
{
    /// <summary>A refused delivery.</summary>
    public TwoPayWebhookException(WebhookFailure reason, string message) : base(message)
    {
        Reason = reason;
    }

    /// <summary>Why it was refused.</summary>
    public WebhookFailure Reason { get; }
}
