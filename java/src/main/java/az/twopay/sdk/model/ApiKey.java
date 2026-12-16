package az.twopay.sdk.model;

import java.time.Instant;
import java.util.Collections;
import java.util.List;

/** One of your API keys (never its secret). */
public final class ApiKey {
  private String id;
  private String label;
  private List<String> allowedIps;
  private String createdAt;
  private String lastUsedAt;
  private String revokedAt;

  private ApiKey() {}

  /** Key id, sent as {@code X-Api-Key}. */
  public String getId() {
    return id;
  }

  public String getLabel() {
    return label;
  }

  /** Allowed client addresses as CIDRs; empty allows any IP. */
  public List<String> getAllowedIps() {
    return allowedIps == null ? Collections.emptyList() : Collections.unmodifiableList(allowedIps);
  }

  public Instant getCreatedAt() {
    return Times.parse(createdAt);
  }

  public Instant getLastUsedAt() {
    return Times.parse(lastUsedAt);
  }

  public Instant getRevokedAt() {
    return Times.parse(revokedAt);
  }
}
