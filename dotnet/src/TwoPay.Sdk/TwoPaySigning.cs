using System;
using System.Collections.Generic;
using System.Globalization;
using System.Security.Cryptography;
using System.Text;

namespace TwoPay.Sdk;

/// <summary>
/// The API's request and webhook signatures, public for your own HTTP stack or tests. A request's
/// <c>X-Signature</c> is hex(HMAC-SHA256(secret, "&lt;timestamp&gt;\n&lt;METHOD&gt;\n&lt;path?query as sent&gt;\n&lt;hex sha256(body)&gt;")).
/// </summary>
public static class TwoPaySigning
{
    /// <summary>Hex SHA-256 of the body (of the empty body when there is none).</summary>
    public static string Sha256Hex(ReadOnlySpan<byte> body) => Convert.ToHexString(SHA256.HashData(body)).ToLowerInvariant();

    /// <summary>The four lines a request signature covers, joined with <c>\n</c>.</summary>
    public static string CanonicalRequest(long timestamp, string method, string pathWithQuery, ReadOnlySpan<byte> body) =>
        string.Concat(
            timestamp.ToString(CultureInfo.InvariantCulture), "\n",
            method.ToUpperInvariant(), "\n",
            pathWithQuery, "\n",
            Sha256Hex(body));

    /// <summary><c>X-Signature</c> for a request.</summary>
    public static string SignRequest(string secret, long timestamp, string method, string pathWithQuery, ReadOnlySpan<byte> body) =>
        HmacHex(secret, Encoding.UTF8.GetBytes(CanonicalRequest(timestamp, method, pathWithQuery, body)));

    /// <summary>The three signing headers for a request.</summary>
    public static IReadOnlyDictionary<string, string> SignedHeaders(string apiKey, string secret, long timestamp, string method, string pathWithQuery, ReadOnlySpan<byte> body) =>
        new Dictionary<string, string>
        {
            ["X-Api-Key"] = apiKey,
            ["X-Timestamp"] = timestamp.ToString(CultureInfo.InvariantCulture),
            ["X-Signature"] = SignRequest(secret, timestamp, method, pathWithQuery, body),
        };

    /// <summary><c>X-2Pay-Signature</c> of a webhook body: hex(HMAC-SHA256(secret, "&lt;timestamp&gt;.&lt;raw body&gt;")).</summary>
    public static string SignWebhook(string secret, string timestamp, ReadOnlySpan<byte> payload)
    {
        var prefix = Encoding.UTF8.GetBytes(timestamp + ".");
        var message = new byte[prefix.Length + payload.Length];
        prefix.CopyTo(message, 0);
        payload.CopyTo(message.AsSpan(prefix.Length));
        return HmacHex(secret, message);
    }

    /// <summary>Constant-time comparison of two hex signatures, ignoring letter case.</summary>
    public static bool SignaturesEqual(string? a, string? b)
    {
        if (a is null || b is null) return false;
        return CryptographicOperations.FixedTimeEquals(
            Encoding.UTF8.GetBytes(a.ToLowerInvariant()),
            Encoding.UTF8.GetBytes(b.ToLowerInvariant()));
    }

    private static string HmacHex(string secret, byte[] message) =>
        Convert.ToHexString(HMACSHA256.HashData(Encoding.UTF8.GetBytes(secret), message)).ToLowerInvariant();
}
