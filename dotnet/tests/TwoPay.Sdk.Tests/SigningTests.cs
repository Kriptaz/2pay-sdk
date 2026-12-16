using System.Text;
using System.Text.Json;
using Xunit;

namespace TwoPay.Sdk.Tests;

/// <summary>
/// Shared by every SDK; the 2Pay API's own tests check the same file against
/// the server's own signing.
/// </summary>
public class SigningTests
{
    private static readonly JsonElement Vectors = JsonDocument.Parse(File.ReadAllText(Repo.VectorsPath)).RootElement;

    public static TheoryData<string> RequestVectors() => new(Vectors.GetProperty("requests").EnumerateArray().Select(v => v.GetProperty("name").GetString()!));

    public static TheoryData<string> WebhookVectors() => new(Vectors.GetProperty("webhooks").EnumerateArray().Select(v => v.GetProperty("name").GetString()!));

    private static JsonElement Vector(string set, string name) =>
        Vectors.GetProperty(set).EnumerateArray().Single(v => v.GetProperty("name").GetString() == name);

    [Theory]
    [MemberData(nameof(RequestVectors))]
    public void SignsRequestsAsTheServerDoes(string name)
    {
        var v = Vector("requests", name);
        var body = Encoding.UTF8.GetBytes(v.GetProperty("body").GetString()!);
        var ts = v.GetProperty("timestamp").GetInt64();
        var method = v.GetProperty("method").GetString()!;
        var path = v.GetProperty("pathWithQuery").GetString()!;
        var secret = v.GetProperty("secret").GetString()!;
        var signature = v.GetProperty("signature").GetString()!;
        Assert.Equal(v.GetProperty("bodySha256").GetString(), TwoPaySigning.Sha256Hex(body));
        Assert.Equal(v.GetProperty("canonical").GetString(), TwoPaySigning.CanonicalRequest(ts, method, path, body));
        Assert.Equal(signature, TwoPaySigning.SignRequest(secret, ts, method, path, body));
        var headers = TwoPaySigning.SignedHeaders("tp_test_k", secret, ts, method, path, body);
        Assert.Equal("tp_test_k", headers["X-Api-Key"]);
        Assert.Equal(ts.ToString(System.Globalization.CultureInfo.InvariantCulture), headers["X-Timestamp"]);
        Assert.Equal(signature, headers["X-Signature"]);
    }

    [Theory]
    [MemberData(nameof(WebhookVectors))]
    public void VerifiesWebhooksAsTheServerSignsThem(string name)
    {
        var v = Vector("webhooks", name);
        var ts = v.GetProperty("timestamp").GetInt64().ToString(System.Globalization.CultureInfo.InvariantCulture);
        var body = v.GetProperty("body").GetString()!;
        var secret = v.GetProperty("secret").GetString()!;
        var signature = v.GetProperty("signature").GetString()!;
        Assert.Equal(signature, TwoPaySigning.SignWebhook(secret, ts, Encoding.UTF8.GetBytes(body)));
        var headers = new Dictionary<string, string?> { ["x-2pay-timestamp"] = ts, ["x-2pay-signature"] = signature };
        var evt = TwoPayWebhooks.Verify(Encoding.UTF8.GetBytes(body), headers, secret, now: DateTimeOffset.FromUnixTimeMilliseconds(v.GetProperty("timestamp").GetInt64() + 1000));
        using var parsed = JsonDocument.Parse(body);
        Assert.Equal(parsed.RootElement.GetProperty("id").GetString(), evt.Id);
        Assert.Equal(parsed.RootElement.GetProperty("type").GetString(), evt.Type);
    }

    [Fact]
    public void ReadsAnOrderUpdatedEvent()
    {
        var v = Vectors.GetProperty("webhooks")[0];
        var ts = v.GetProperty("timestamp").GetInt64();
        var signature = v.GetProperty("signature").GetString()!.ToUpperInvariant();
        string? Header(string name) => name.Equals("X-2Pay-Timestamp", StringComparison.OrdinalIgnoreCase) ? ts.ToString(System.Globalization.CultureInfo.InvariantCulture)
            : name.Equals("X-2Pay-Signature", StringComparison.OrdinalIgnoreCase) ? signature : null;
        var evt = TwoPayWebhooks.Verify(v.GetProperty("body").GetString()!, Header, v.GetProperty("secret").GetString()!, now: DateTimeOffset.FromUnixTimeMilliseconds(ts));
        Assert.Equal("evt_1042", evt.Id);
        Assert.True(evt.IsOrderUpdated);
        Assert.False(evt.IsPing);
        Assert.Equal(OrderStatus.Completed, evt.Data.Status);
        Assert.Equal(OrderStatus.Completed, evt.Data.Order!.Status);
        Assert.True(evt.CreatedAt > DateTimeOffset.UnixEpoch);
    }

    [Fact]
    public void RefusesAMissingHeaderAnotherBodyAnotherSecretAndAnOldOrFutureTimestamp()
    {
        var v = Vectors.GetProperty("webhooks")[0];
        var ts = v.GetProperty("timestamp").GetInt64();
        var body = v.GetProperty("body").GetString()!;
        var secret = v.GetProperty("secret").GetString()!;
        var sig = v.GetProperty("signature").GetString()!;
        var at = DateTimeOffset.FromUnixTimeMilliseconds(ts);
        var tsText = ts.ToString(System.Globalization.CultureInfo.InvariantCulture);

        Assert.Equal(WebhookFailure.MissingHeader, Failure(body, tsText, null, secret, at));
        // A body parsed and serialized again is not the body that was signed.
        var reformatted = JsonSerializer.Serialize(JsonDocument.Parse(body).RootElement, new JsonSerializerOptions { WriteIndented = true });
        Assert.Equal(WebhookFailure.InvalidSignature, Failure(reformatted, tsText, sig, secret, at));
        Assert.Equal(WebhookFailure.InvalidSignature, Failure(body, tsText, sig, "whsec_other", at));
        Assert.Equal(WebhookFailure.InvalidSignature, Failure(body, tsText, sig[2..], secret, at));
        Assert.Equal(WebhookFailure.TimestampOutOfRange, Failure(body, tsText, sig, secret, at.AddMilliseconds(5 * 60 * 1000 + 1)));
        Assert.Equal(WebhookFailure.TimestampOutOfRange, Failure(body, tsText, sig, secret, at.AddMilliseconds(-5 * 60 * 1000 - 1)));
        Assert.Equal(WebhookFailure.TimestampOutOfRange, Failure(body, "soon", sig, secret, at));
        Assert.Equal("evt_1042", Verify(body, tsText, sig, secret, at.AddMinutes(9), TimeSpan.FromMinutes(10)).Id);
        Assert.Throws<ArgumentException>(() => Verify(body, tsText, sig, "", at));
    }

    [Fact]
    public void RefusesACorrectlySignedBodyThatIsNotAnEvent()
    {
        var now = DateTimeOffset.UtcNow;
        var ts = now.ToUnixTimeMilliseconds().ToString(System.Globalization.CultureInfo.InvariantCulture);
        foreach (var body in new[] { "not json", "[]", "{\"id\":\"evt_1\"}" })
        {
            var sig = TwoPaySigning.SignWebhook("whsec_x", ts, Encoding.UTF8.GetBytes(body));
            Assert.Equal(WebhookFailure.InvalidBody, Failure(body, ts, sig, "whsec_x", now));
        }
    }

    [Fact]
    public void ComparesSignaturesIgnoringCase()
    {
        Assert.True(TwoPaySigning.SignaturesEqual("abcdef", "ABCDEF"));
        Assert.False(TwoPaySigning.SignaturesEqual("abcdef", "abcde0"));
        Assert.False(TwoPaySigning.SignaturesEqual("abcdef", null));
    }

    private static WebhookEvent Verify(string body, string? ts, string? sig, string secret, DateTimeOffset now, TimeSpan? tolerance = null)
    {
        var headers = new Dictionary<string, string?>();
        if (ts is not null) headers["X-2Pay-Timestamp"] = ts;
        if (sig is not null) headers["X-2Pay-Signature"] = sig;
        return TwoPayWebhooks.Verify(Encoding.UTF8.GetBytes(body), headers, secret, tolerance, now);
    }

    private static WebhookFailure Failure(string body, string? ts, string? sig, string secret, DateTimeOffset now) =>
        Assert.Throws<TwoPayWebhookException>(() => Verify(body, ts, sig, secret, now)).Reason;
}
