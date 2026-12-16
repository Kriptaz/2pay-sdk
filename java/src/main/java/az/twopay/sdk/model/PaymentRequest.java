package az.twopay.sdk.model;

import java.util.Objects;

/** The payment notice: the bank transfer {@code reference} of a buy, or the {@code txHash} of a sell. */
public final class PaymentRequest {
  private final String reference;
  private final String txHash;

  private PaymentRequest(String reference, String txHash) {
    this.reference = reference;
    this.txHash = txHash;
  }

  /** A buy: your bank's reference for the AZN transfer. */
  public static PaymentRequest reference(String reference) {
    return new PaymentRequest(Objects.requireNonNull(reference, "reference"), null);
  }

  /** A sell: the hash of the stablecoin transfer to 2Pay's deposit address. */
  public static PaymentRequest txHash(String txHash) {
    return new PaymentRequest(null, Objects.requireNonNull(txHash, "txHash"));
  }

  public String getReference() {
    return reference;
  }

  public String getTxHash() {
    return txHash;
  }
}
