package az.twopay.sdk.model;

import com.fasterxml.jackson.annotation.JsonProperty;

/** What the sandbox simulator does to an order. */
public enum SimulateAction {
  @JsonProperty("complete") COMPLETE,
  @JsonProperty("reject") REJECT,
  @JsonProperty("expire") EXPIRE,
  @JsonProperty("pause_deposit") PAUSE_DEPOSIT,
  @JsonProperty("resume_deposit") RESUME_DEPOSIT
}
