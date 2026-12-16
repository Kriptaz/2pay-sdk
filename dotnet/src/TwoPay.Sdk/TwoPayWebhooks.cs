using System;
using System.Collections.Generic;
using System.Globalization;
using System.Text;
using System.Text.Json;

namespace TwoPay.Sdk;

/// <summary>
/// Verifies webhook deliveries from 2Pay. Use the raw body exactly as received, before any JSON
/// parsing: the signature covers those bytes.
/// </summary>
/// <example>
/// <code>
/// var evt = TwoPayWebhooks.Verify(body, name => Request.Headers[name], webhookSecret);
/// </code>
/// </example>
public static class TwoPayWebhooks
{
    /// <summary>5 minutes, as the API's own signature window.</summary>
    public static readonly TimeSpan DefaultTolerance = TimeSpan.FromMinutes(5);

    /// <summary>
    /// Checks a delivery: both signing headers present, <c>X-2Pay-Signature</c> the HMAC of
    /// "&lt;X-2Pay-Timestamp&gt;.&lt;raw body&gt;" (compared in constant time), the timestamp within
    /// <paramref name="tolerance"/> of <paramref name="now"/>, and a body that is an event.
    /// Deduplicate on the event's id: deliveries can repeat and arrive out of order.
    /// </summary>
    /// <param name="payload">The raw body.</param>
    /// <param name="header">Looks a header up by name; your server's lookup should ignore letter case
    /// (ASP.NET Core's <c>name =&gt; Request.Headers[name]</c> does).</param>
    /// <param name="secret">The webhook secret (<c>whsec_…</c>).</param>
    /// <param name="tolerance">Default 5 minutes.</param>
    /// <param name="now">Default the current time.</param>
    /// <exception cref="TwoPayWebhookException">When any check fails.</exception>
    public static WebhookEvent Verify(ReadOnlySpan<byte> payload, Func<string, string?> header, string secret, TimeSpan? tolerance = null, DateTimeOffset? now = null)
    {
        ArgumentNullException.ThrowIfNull(header);
        if (string.IsNullOrEmpty(secret)) throw new ArgumentException("secret is required", nameof(secret));
        var timestamp = Trim(header("X-2Pay-Timestamp"));
        var signature = Trim(header("X-2Pay-Signature"));
        if (timestamp is null || signature is null)
        {
            throw new TwoPayWebhookException(WebhookFailure.MissingHeader, "The X-2Pay-Timestamp and X-2Pay-Signature headers are required");
        }
        if (timestamp.Length > 16 || !long.TryParse(timestamp, NumberStyles.None, CultureInfo.InvariantCulture, out var sentAt))
        {
            throw new TwoPayWebhookException(WebhookFailure.TimestampOutOfRange, "X-2Pay-Timestamp is not unix time in milliseconds");
        }
        if (!TwoPaySigning.SignaturesEqual(signature, TwoPaySigning.SignWebhook(secret, timestamp, payload)))
        {
            throw new TwoPayWebhookException(WebhookFailure.InvalidSignature, "The webhook signature does not match the body");
        }
        var nowMs = (now ?? DateTimeOffset.UtcNow).ToUnixTimeMilliseconds();
        if (Math.Abs(nowMs - sentAt) > (tolerance ?? DefaultTolerance).TotalMilliseconds)
        {
            throw new TwoPayWebhookException(WebhookFailure.TimestampOutOfRange, "The webhook timestamp is too far from now");
        }
        try
        {
            using var doc = JsonDocument.Parse(payload.ToArray());
            var root = doc.RootElement;
            if (root.ValueKind != JsonValueKind.Object
                || !root.TryGetProperty("id", out var id) || id.ValueKind != JsonValueKind.String
                || !root.TryGetProperty("type", out var type) || type.ValueKind != JsonValueKind.String
                || !root.TryGetProperty("data", out var data) || data.ValueKind != JsonValueKind.Object)
            {
                throw new TwoPayWebhookException(WebhookFailure.InvalidBody, "The webhook body is not a 2Pay event");
            }
            return root.Deserialize<WebhookEvent>(Json.Options)
                ?? throw new TwoPayWebhookException(WebhookFailure.InvalidBody, "The webhook body is not a 2Pay event");
        }
        catch (JsonException)
        {
            throw new TwoPayWebhookException(WebhookFailure.InvalidBody, "The webhook body is not valid JSON");
        }
    }

    /// <summary>As <see cref="Verify(ReadOnlySpan{byte}, Func{string, string?}, string, TimeSpan?, DateTimeOffset?)"/>, with the body as UTF-8 text.</summary>
    public static WebhookEvent Verify(string payload, Func<string, string?> header, string secret, TimeSpan? tolerance = null, DateTimeOffset? now = null)
    {
        ArgumentNullException.ThrowIfNull(payload);
        return Verify(Encoding.UTF8.GetBytes(payload), header, secret, tolerance, now);
    }

    /// <summary>As the other overloads, with the headers as name/value pairs in any letter case.</summary>
    public static WebhookEvent Verify(ReadOnlySpan<byte> payload, IEnumerable<KeyValuePair<string, string?>> headers, string secret, TimeSpan? tolerance = null, DateTimeOffset? now = null)
    {
        ArgumentNullException.ThrowIfNull(headers);
        return Verify(payload, name => Find(headers, name), secret, tolerance, now);
    }

    private static string? Find(IEnumerable<KeyValuePair<string, string?>> headers, string name)
    {
        foreach (var pair in headers)
        {
            if (string.Equals(pair.Key, name, StringComparison.OrdinalIgnoreCase)) return pair.Value;
        }
        return null;
    }

    private static string? Trim(string? value)
    {
        var t = value?.Trim();
        return string.IsNullOrEmpty(t) ? null : t;
    }
}
