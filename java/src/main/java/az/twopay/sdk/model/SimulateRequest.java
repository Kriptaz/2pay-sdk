package az.twopay.sdk.model;

import java.math.BigDecimal;
import java.util.Objects;

/** What the sandbox simulator does to one of your sandbox orders. */
public final class SimulateRequest {
  private final SimulateAction action;
  private final String reason;
  private final String usdtReceived;

  private SimulateRequest(SimulateAction action, String reason, String usdtReceived) {
    this.action = action;
    this.reason = reason;
    this.usdtReceived = usdtReceived;
  }

  /** Complete a {@code payment_submitted} order as ordered. */
  public static SimulateRequest complete() {
    return new SimulateRequest(SimulateAction.COMPLETE, null, null);
  }

  /** Complete a reported sell for the stablecoin that arrived (less than ordered: {@code payout.adjusted}). */
  public static SimulateRequest complete(BigDecimal usdtReceived) {
    return new SimulateRequest(SimulateAction.COMPLETE, null, Objects.requireNonNull(usdtReceived, "usdtReceived").toPlainString());
  }

  /** Reject a {@code payment_submitted} order with the simulator's default reason. */
  public static SimulateRequest reject() {
    return new SimulateRequest(SimulateAction.REJECT, null, null);
  }

  /** Reject a {@code payment_submitted} order; the reason (3–500 characters) becomes its {@code rejectionReason}. */
  public static SimulateRequest reject(String reason) {
    return new SimulateRequest(SimulateAction.REJECT, Objects.requireNonNull(reason, "reason"), null);
  }

  /** End a {@code pending_payment} order's payment window now. */
  public static SimulateRequest expire() {
    return new SimulateRequest(SimulateAction.EXPIRE, null, null);
  }

  /** Pause 2Pay's deposit address on a sell order's network, for your company only. */
  public static SimulateRequest pauseDeposit() {
    return new SimulateRequest(SimulateAction.PAUSE_DEPOSIT, null, null);
  }

  /** End the pause. */
  public static SimulateRequest resumeDeposit() {
    return new SimulateRequest(SimulateAction.RESUME_DEPOSIT, null, null);
  }

  public SimulateAction getAction() {
    return action;
  }

  public String getReason() {
    return reason;
  }

  public String getUsdtReceived() {
    return usdtReceived;
  }
}
