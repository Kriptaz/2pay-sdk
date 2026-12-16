using System;
using System.Linq;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace TwoPay.Sdk;

/// <summary>Signs, sends and retries the API's requests, and maps its answers.</summary>
internal sealed partial class Transport : IDisposable
{
    private static readonly TimeSpan MaxRetryAfter = TimeSpan.FromSeconds(30);

    private readonly string _apiKey;
    private readonly string _apiSecret;
    private readonly string _baseUrl;
    private readonly string _userAgent;
    private readonly HttpClient _http;
    private readonly bool _ownsHttp;
    private readonly TimeSpan _timeout;
    private readonly int _maxRetries;
    private long _lastTimestamp;

    public Transport(string apiKey, string apiSecret, string baseUrl, string userAgent, HttpClient http, bool ownsHttp, TimeSpan timeout, int maxRetries)
    {
        _apiKey = apiKey;
        _apiSecret = apiSecret;
        _baseUrl = baseUrl;
        _userAgent = userAgent;
        _http = http;
        _ownsHttp = ownsHttp;
        _timeout = timeout;
        _maxRetries = maxRetries;
    }

    [GeneratedRegex("^[A-Za-z0-9._:-]{1,64}$")]
    private static partial Regex OrderIdPattern();

    public async Task<T> CallAsync<T>(OperationInfo op, string? id, string? query, object? body, RequestOptions? options, CancellationToken cancellationToken)
        where T : ApiResource
    {
        var path = op.Path.Contains("{id}", StringComparison.Ordinal) ? op.Path.Replace("{id}", OrderId(id), StringComparison.Ordinal) : op.Path;
        var raw = body is null ? null : JsonSerializer.SerializeToUtf8Bytes(body, body.GetType(), Json.Options);
        var answer = await SendAsync(op, path + query, raw, options, signed: true, cancellationToken).ConfigureAwait(false);
        T? result;
        try
        {
            result = JsonSerializer.Deserialize<T>(answer.Body, Json.Options);
        }
        catch (JsonException e)
        {
            throw new TwoPayException($"2Pay answered {op.OperationId} with a body that is not the expected JSON (request {answer.Info.RequestId})", e);
        }
        if (result is null) throw new TwoPayException($"2Pay answered {op.OperationId} with an empty body (request {answer.Info.RequestId})");
        result.LastResponse = answer.Info;
        return result;
    }

    public async Task<string> TextAsync(OperationInfo op, RequestOptions? options, CancellationToken cancellationToken)
    {
        var answer = await SendAsync(op, op.Path, null, options, signed: false, cancellationToken).ConfigureAwait(false);
        return Encoding.UTF8.GetString(answer.Body);
    }

    private async Task<Answer> SendAsync(OperationInfo op, string pathWithQuery, byte[]? body, RequestOptions? options, bool signed, CancellationToken cancellationToken)
    {
        var timeout = options?.Timeout ?? _timeout;
        var retries = options?.MaxRetries ?? _maxRetries;
        var url = new Uri(_baseUrl + pathWithQuery, UriKind.Absolute);
        for (var attempt = 0; ; attempt++)
        {
            using var request = new HttpRequestMessage(new HttpMethod(op.Method), url);
            request.Headers.Accept.Add(new MediaTypeWithQualityHeaderValue("application/json"));
            request.Headers.TryAddWithoutValidation("User-Agent", _userAgent);
            if (body is not null)
            {
                request.Content = new ByteArrayContent(body);
                request.Content.Headers.ContentType = new MediaTypeHeaderValue("application/json");
            }
            if (signed)
            {
                // A fresh timestamp, so a fresh signature, on every attempt: the API accepts each once.
                var headers = TwoPaySigning.SignedHeaders(_apiKey, _apiSecret, NextTimestamp(), op.Method, pathWithQuery, body ?? Array.Empty<byte>());
                foreach (var header in headers) request.Headers.TryAddWithoutValidation(header.Key, header.Value);
            }

            using var attemptCts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
            attemptCts.CancelAfter(timeout);
            HttpResponseMessage response;
            byte[] answerBody;
            try
            {
                response = await _http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, attemptCts.Token).ConfigureAwait(false);
                answerBody = await response.Content.ReadAsByteArrayAsync(attemptCts.Token).ConfigureAwait(false);
            }
            catch (OperationCanceledException e) when (!cancellationToken.IsCancellationRequested)
            {
                if (op.RetrySafe && attempt < retries)
                {
                    await Task.Delay(Backoff(attempt), cancellationToken).ConfigureAwait(false);
                    continue;
                }
                throw new TwoPayConnectionException($"No answer from 2Pay within {timeout.TotalMilliseconds:0} ms", e, timedOut: true);
            }
            catch (HttpRequestException e)
            {
                if (op.RetrySafe && attempt < retries)
                {
                    await Task.Delay(Backoff(attempt), cancellationToken).ConfigureAwait(false);
                    continue;
                }
                throw new TwoPayConnectionException("Could not reach 2Pay: " + e.Message, e, timedOut: false);
            }

            using (response)
            {
                var info = new ResponseInfo(
                    (int)response.StatusCode,
                    First(response, "X-Request-Id"),
                    First(response, "X-2Pay-Environment"),
                    First(response, "Idempotent-Replayed") == "true");
                if (response.IsSuccessStatusCode) return new Answer(answerBody, info);

                var error = ApiError(info, answerBody);
                if (attempt < retries && Retryable(error, op.RetrySafe))
                {
                    var wait = RetryAfter(response) ?? Backoff(attempt);
                    if (wait <= MaxRetryAfter)
                    {
                        await Task.Delay(wait, cancellationToken).ConfigureAwait(false);
                        continue;
                    }
                }
                throw error;
            }
        }
    }

    /// <summary>
    /// Unix milliseconds, never the same twice for this client: two identical requests in the same
    /// millisecond would otherwise carry the same signature, and the API accepts each signature once.
    /// </summary>
    private long NextTimestamp()
    {
        while (true)
        {
            var last = Interlocked.Read(ref _lastTimestamp);
            var next = Math.Max(DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), last + 1);
            if (Interlocked.CompareExchange(ref _lastTimestamp, next, last) == last) return next;
        }
    }

    internal static string OrderId(string? id)
    {
        if (id is null || !OrderIdPattern().IsMatch(id) || id == "." || id == "..")
        {
            throw new ArgumentException(
                "An order id is a 2Pay order id or your clientOrderId (1-64 of A-Z a-z 0-9 . _ : -), got " + (id is null ? "null" : $"\"{id}\""),
                nameof(id));
        }
        return id;
    }

    /// <summary>Percent-encodes a query value as JavaScript's encodeURIComponent does.</summary>
    internal static string Encode(string value)
    {
        var sb = new StringBuilder();
        foreach (var b in Encoding.UTF8.GetBytes(value))
        {
            var c = (char)b;
            if (b < 0x80 && (char.IsAsciiLetterOrDigit(c) || "-_.!~*'()".Contains(c, StringComparison.Ordinal))) sb.Append(c);
            else sb.Append('%').Append(b.ToString("X2", System.Globalization.CultureInfo.InvariantCulture));
        }
        return sb.ToString();
    }

    private static string? First(HttpResponseMessage response, string name) =>
        response.Headers.TryGetValues(name, out var values) ? values.FirstOrDefault() : null;

    private static TwoPayApiException ApiError(ResponseInfo info, byte[] body)
    {
        var text = Encoding.UTF8.GetString(body).Trim();
        var code = "HTTP_" + info.Status;
        var message = text.Length == 0 ? "2Pay answered HTTP " + info.Status : text[..Math.Min(200, text.Length)];
        try
        {
            using var doc = JsonDocument.Parse(body);
            if (doc.RootElement.ValueKind == JsonValueKind.Object && doc.RootElement.TryGetProperty("error", out var error) && error.ValueKind == JsonValueKind.Object)
            {
                if (error.TryGetProperty("code", out var c) && c.ValueKind == JsonValueKind.String) code = c.GetString()!;
                if (error.TryGetProperty("message", out var m) && m.ValueKind == JsonValueKind.String) message = m.GetString()!;
            }
        }
        catch (JsonException)
        {
            // Not the API's JSON (a proxy's page, for example): keep the status.
        }
        return new TwoPayApiException(info.Status, code, message, info.RequestId, info.Environment);
    }

    /// <summary>
    /// 429 and 503 RATE_UNAVAILABLE are refused before anything happens, so every call may repeat
    /// them; other server errors only calls that are safe to send twice.
    /// </summary>
    private static bool Retryable(TwoPayApiException error, bool retrySafe) =>
        error.Status == 429 || error.Code == "RATE_UNAVAILABLE" || (retrySafe && error.Status is 500 or 502 or 503 or 504);

    private static TimeSpan? RetryAfter(HttpResponseMessage response)
    {
        var header = response.Headers.RetryAfter;
        if (header is null) return null;
        if (header.Delta is { } delta) return delta < TimeSpan.Zero ? null : delta;
        if (header.Date is { } date)
        {
            var wait = date - DateTimeOffset.UtcNow;
            return wait < TimeSpan.Zero ? TimeSpan.Zero : wait;
        }
        return null;
    }

    private static TimeSpan Backoff(int attempt)
    {
        var baseMs = Math.Min(500L << Math.Min(attempt, 10), 8_000L);
        return TimeSpan.FromMilliseconds(baseMs / 2 + Random.Shared.NextInt64(baseMs / 2 + 1));
    }

    public void Dispose()
    {
        if (_ownsHttp) _http.Dispose();
    }

    private sealed record Answer(byte[] Body, ResponseInfo Info);
}
