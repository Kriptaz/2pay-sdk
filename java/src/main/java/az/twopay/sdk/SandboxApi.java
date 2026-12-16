package az.twopay.sdk;

import az.twopay.sdk.model.Order;
import az.twopay.sdk.model.SimulateRequest;
import java.util.Objects;

/** The sandbox's simulator: works with a sandbox ({@code tp_test_}) key only. */
public final class SandboxApi {
  private final Transport transport;
  private final Environment environment;

  SandboxApi(Transport transport, Environment environment) {
    this.transport = transport;
    this.environment = environment;
  }

  /**
   * Completes, rejects or expires a sandbox order now, or pauses and resumes 2Pay's deposit
   * address on a sell order's network for your company.
   *
   * @throws IllegalStateException with a live key, before anything is sent
   */
  public Order simulate(String id, SimulateRequest request) {
    return simulate(id, request, null);
  }

  public Order simulate(String id, SimulateRequest request, RequestOptions options) {
    if (environment != Environment.SANDBOX) throw new IllegalStateException("sandbox().simulate works only with a sandbox (tp_test_) key");
    return transport.call(Operation.SIMULATE_ORDER, id, null, Objects.requireNonNull(request, "request"), Order.class, options);
  }
}
