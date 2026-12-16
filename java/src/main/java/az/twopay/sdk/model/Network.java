package az.twopay.sdk.model;

import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;
import com.fasterxml.jackson.annotation.JsonProperty;

/** Networks, in 2Pay's order (USDC is not on TRC20, TON or MANTLE). */
public enum Network {
  /** TRON (TRC20). */
  @JsonProperty("TRC20") TRC20,
  /** BNB Chain (BEP20). */
  @JsonProperty("BEP20") BEP20,
  /** Solana. */
  @JsonProperty("SOL") SOL,
  /** Arbitrum One. */
  @JsonProperty("ARBITRUM") ARBITRUM,
  /** Avalanche C-Chain. */
  @JsonProperty("AVAXC") AVAXC,
  /** TON. */
  @JsonProperty("TON") TON,
  /** Ethereum (ERC20). */
  @JsonProperty("ERC20") ERC20,
  /** Mantle. */
  @JsonProperty("MANTLE") MANTLE,
  /** A network this version of the SDK does not know. */
  @JsonEnumDefaultValue UNKNOWN
}
