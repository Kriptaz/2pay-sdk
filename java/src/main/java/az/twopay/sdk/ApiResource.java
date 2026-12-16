package az.twopay.sdk;

import com.fasterxml.jackson.annotation.JsonIgnore;

/** A result of the API, with the details of the answer it came in. */
public abstract class ApiResource {
  @JsonIgnore private transient ResponseInfo lastResponse;

  /** Status, {@code X-Request-Id}, environment and idempotent replay of the answer; {@code null} for an object you made or a webhook's. */
  public ResponseInfo getLastResponse() {
    return lastResponse;
  }

  void setLastResponse(ResponseInfo info) {
    this.lastResponse = info;
  }
}
