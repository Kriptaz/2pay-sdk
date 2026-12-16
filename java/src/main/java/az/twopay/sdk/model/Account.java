package az.twopay.sdk.model;

import az.twopay.sdk.ApiResource;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collections;
import java.util.List;

/** What 2Pay has on file for your company. */
public final class Account extends ApiResource {
  private String id;
  private String name;
  private String status;
  private String payoutAccount;
  private BigDecimal maxOrderAzn;
  private BigDecimal dailyLimitAzn;
  private String webhookUrl;
  private String createdAt;
  private String kind;
  private String taxId;
  private String contactEmail;
  private List<ApiKey> keys;

  private Account() {}

  public String getId() {
    return id;
  }

  public String getName() {
    return name;
  }

  /** {@code active} or {@code suspended}. */
  public String getStatus() {
    return status;
  }

  /** Where 2Pay pays AZN for your sell orders (the account in use), or {@code null}. */
  public String getPayoutAccount() {
    return payoutAccount;
  }

  public BigDecimal getMaxOrderAzn() {
    return maxOrderAzn;
  }

  public BigDecimal getDailyLimitAzn() {
    return dailyLimitAzn;
  }

  public String getWebhookUrl() {
    return webhookUrl;
  }

  public Instant getCreatedAt() {
    return Times.parse(createdAt);
  }

  /** {@code bank}, {@code fintech}, {@code payment_provider}, {@code crypto_business}, {@code other} or {@code null}. */
  public String getKind() {
    return kind;
  }

  public String getTaxId() {
    return taxId;
  }

  public String getContactEmail() {
    return contactEmail;
  }

  /** Every key, revoked ones included, oldest first. */
  public List<ApiKey> getKeys() {
    return keys == null ? Collections.emptyList() : Collections.unmodifiableList(keys);
  }
}
