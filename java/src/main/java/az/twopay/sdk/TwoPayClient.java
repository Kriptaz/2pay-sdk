package az.twopay.sdk;

import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Objects;

/**
 * Client of the 2Pay B2B API v1. It signs every request (HMAC-SHA256 over the timestamp, method,
 * path with query and body hash, with a fresh timestamp on every attempt), retries what is safe to
 * retry, and throws {@link TwoPayApiException} with the API's stable code. Immutable and safe to
 * share between threads; make one and keep it.
 *
 * <pre>{@code
 * TwoPayClient twopay = TwoPayClient.builder()
 *     .apiKey(System.getenv("TWOPAY_API_KEY"))
 *     .apiSecret(System.getenv("TWOPAY_API_SECRET"))
 *     .build();
 * Quote quote = twopay.quotes().create(QuoteRequest.buy(new BigDecimal("1700.00"), Network.TRC20));
 * Order order = twopay.orders().create(OrderRequest.buy(quote.getId(), "inv-42", "T…"));
 * }</pre>
 */
public final class TwoPayClient {
  private final Environment environment;
  private final String baseUrl;
  private final Transport transport;
  private final RatesApi rates;
  private final QuotesApi quotes;
  private final OrdersApi orders;
  private final AccountApi account;
  private final WebhooksApi webhooks;
  private final SandboxApi sandbox;

  private TwoPayClient(Builder b) {
    if (b.apiKey == null || b.apiKey.trim().isEmpty()) throw new IllegalArgumentException("apiKey is required");
    if (b.apiSecret == null || b.apiSecret.trim().isEmpty()) throw new IllegalArgumentException("apiSecret is required");
    String apiKey = b.apiKey.trim();
    Environment fromKey = Environment.fromKey(apiKey);
    if (fromKey != null && b.environment != null && b.environment != fromKey) {
      throw new IllegalArgumentException("A " + fromKey.keyPrefix() + " key belongs to the " + fromKey.id() + " API, not " + b.environment.id());
    }
    Environment env = b.environment != null ? b.environment : fromKey;
    if (env == null) throw new IllegalArgumentException("apiKey must start with tp_live_ or tp_test_ (or set the environment)");
    this.environment = env;
    this.baseUrl = normalizeBaseUrl(b.baseUrl != null ? b.baseUrl : env.baseUrl());
    HttpClient http = b.httpClient != null
        ? b.httpClient
        : HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
    String userAgent = "2pay-sdk-java/" + Version.SDK_VERSION + " java/" + System.getProperty("java.version")
        + (b.userAgent != null && !b.userAgent.isEmpty() ? " " + b.userAgent : "");
    this.transport = new Transport(apiKey, b.apiSecret.trim(), baseUrl, userAgent, http, b.timeout, b.maxRetries);
    this.rates = new RatesApi(transport);
    this.quotes = new QuotesApi(transport);
    this.orders = new OrdersApi(transport);
    this.account = new AccountApi(transport);
    this.webhooks = new WebhooksApi(transport);
    this.sandbox = new SandboxApi(transport, env);
  }

  public static Builder builder() {
    return new Builder();
  }

  /** {@link Environment#LIVE} or {@link Environment#SANDBOX}. */
  public Environment getEnvironment() {
    return environment;
  }

  /** The origin requests go to, e.g. {@code https://api.2pay.az}. */
  public String getBaseUrl() {
    return baseUrl;
  }

  /** {@code GET /v1/rates}. */
  public RatesApi rates() {
    return rates;
  }

  /** {@code POST /v1/quotes}. */
  public QuotesApi quotes() {
    return quotes;
  }

  /** Orders: create, get, list, payment notice, cancel. */
  public OrdersApi orders() {
    return orders;
  }

  /** {@code GET /v1/account}. */
  public AccountApi account() {
    return account;
  }

  /** {@code POST /v1/webhooks/test}. To verify deliveries, see {@link Webhooks}. */
  public WebhooksApi webhooks() {
    return webhooks;
  }

  /** The sandbox's simulator (sandbox keys only). */
  public SandboxApi sandbox() {
    return sandbox;
  }

  /** The OpenAPI 3.1 document of the API, as YAML text (not signed). */
  public String openApi() {
    return openApi(null);
  }

  public String openApi(RequestOptions options) {
    return transport.text(Operation.GET_OPEN_API, options);
  }

  static String normalizeBaseUrl(String raw) {
    URI uri;
    try {
      uri = new URI(raw);
    } catch (URISyntaxException e) {
      throw new IllegalArgumentException("baseUrl is not a URL: " + raw, e);
    }
    if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme())) throw new IllegalArgumentException("baseUrl must be http(s): " + raw);
    if (uri.getHost() == null) throw new IllegalArgumentException("baseUrl has no host: " + raw);
    String path = uri.getRawPath() == null ? "" : uri.getRawPath().replaceAll("/+$", "");
    if ((!path.isEmpty() && !path.equals("/v1")) || uri.getRawQuery() != null || uri.getRawFragment() != null) {
      throw new IllegalArgumentException("baseUrl must be the API's origin, e.g. https://api.2pay.az (optionally ending in /v1): " + raw);
    }
    return uri.getScheme() + "://" + uri.getRawAuthority();
  }

  /** Settings of a {@link TwoPayClient}. */
  public static final class Builder {
    private String apiKey;
    private String apiSecret;
    private Environment environment;
    private String baseUrl;
    private Duration timeout = Duration.ofSeconds(30);
    private int maxRetries = 2;
    private HttpClient httpClient;
    private String userAgent;

    private Builder() {}

    /** Key id: {@code tp_live_…} (live) or {@code tp_test_…} (sandbox). */
    public Builder apiKey(String apiKey) {
      this.apiKey = apiKey;
      return this;
    }

    /** The key's secret ({@code tps_…}). Keep it on your servers, in a secrets manager. */
    public Builder apiSecret(String apiSecret) {
      this.apiSecret = apiSecret;
      return this;
    }

    /** Defaults to the key's environment. */
    public Builder environment(Environment environment) {
      this.environment = environment;
      return this;
    }

    /** Another address for the API, e.g. a local mock: an origin such as {@code http://localhost:8080}, optionally with {@code /v1}. */
    public Builder baseUrl(String baseUrl) {
      this.baseUrl = baseUrl;
      return this;
    }

    /** Per attempt (default 30 seconds). */
    public Builder timeout(Duration timeout) {
      Objects.requireNonNull(timeout, "timeout");
      if (timeout.isZero() || timeout.isNegative()) throw new IllegalArgumentException("timeout must be positive");
      this.timeout = timeout;
      return this;
    }

    /** Extra attempts after a failure that is safe to retry (default 2; 0 turns retries off). */
    public Builder maxRetries(int maxRetries) {
      if (maxRetries < 0 || maxRetries > 10) throw new IllegalArgumentException("maxRetries must be from 0 to 10");
      this.maxRetries = maxRetries;
      return this;
    }

    /** Your own {@link HttpClient} (a proxy, an executor); it should not follow redirects. */
    public Builder httpClient(HttpClient httpClient) {
      this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
      return this;
    }

    /** Appended to the SDK's User-Agent, e.g. {@code acme-treasury/3.1}. */
    public Builder userAgent(String userAgent) {
      this.userAgent = userAgent;
      return this;
    }

    public TwoPayClient build() {
      return new TwoPayClient(this);
    }
  }
}
