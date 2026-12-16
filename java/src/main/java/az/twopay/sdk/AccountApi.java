package az.twopay.sdk;

import az.twopay.sdk.model.Account;

/** Your company as 2Pay has it on file. */
public final class AccountApi {
  private final Transport transport;

  AccountApi(Transport transport) {
    this.transport = transport;
  }

  /** Your company, limits, payout account, webhook URL and API keys. */
  public Account get() {
    return get(null);
  }

  public Account get(RequestOptions options) {
    return transport.call(Operation.GET_ACCOUNT, null, null, null, Account.class, options);
  }
}
