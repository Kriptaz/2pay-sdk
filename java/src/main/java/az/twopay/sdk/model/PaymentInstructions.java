package az.twopay.sdk.model;

/**
 * How to pay an order: {@code bank_transfer} (buy) with {@code bankAccount} and {@code reference},
 * or {@code crypto_deposit} (sell) with {@code network} and {@code address}.
 */
public final class PaymentInstructions {
  private String method;
  private Money amount;
  private String bankAccount;
  private String reference;
  private Network network;
  private String address;
  private Boolean paused;

  private PaymentInstructions() {}

  /** {@code bank_transfer} or {@code crypto_deposit}. */
  public String getMethod() {
    return method;
  }

  /** Exactly what to pay. */
  public Money getAmount() {
    return amount;
  }

  /** bank_transfer: 2Pay's bank account to transfer the AZN to. */
  public String getBankAccount() {
    return bankAccount;
  }

  /** bank_transfer: put it in the transfer description. */
  public String getReference() {
    return reference;
  }

  /** crypto_deposit: the network to send on. */
  public Network getNetwork() {
    return network;
  }

  /** crypto_deposit: 2Pay's deposit address on the network. */
  public String getAddress() {
    return address;
  }

  /** crypto_deposit: {@code true} while selling into this address is paused; do not send the stablecoin then. */
  public boolean isPaused() {
    return Boolean.TRUE.equals(paused);
  }
}
