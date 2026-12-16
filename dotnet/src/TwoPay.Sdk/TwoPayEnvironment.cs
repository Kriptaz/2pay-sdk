using System;

namespace TwoPay.Sdk;

/// <summary>Which 2Pay API a key belongs to.</summary>
public enum TwoPayEnvironment
{
    /// <summary>https://api.2pay.az, keys <c>tp_live_…</c>.</summary>
    Live,

    /// <summary>https://api-sandbox.2pay.az, keys <c>tp_test_…</c>: test orders, simulated payments.</summary>
    Sandbox,
}

/// <summary>Addresses and key prefixes of the environments.</summary>
public static class TwoPayEnvironments
{
    /// <summary>The live API's origin.</summary>
    public const string LiveBaseUrl = "https://api.2pay.az";

    /// <summary>The sandbox's origin.</summary>
    public const string SandboxBaseUrl = "https://api-sandbox.2pay.az";

    /// <summary>The origin of an environment.</summary>
    public static string BaseUrl(this TwoPayEnvironment environment) =>
        environment == TwoPayEnvironment.Live ? LiveBaseUrl : SandboxBaseUrl;

    /// <summary><c>tp_live_</c> or <c>tp_test_</c>.</summary>
    public static string KeyPrefix(this TwoPayEnvironment environment) =>
        environment == TwoPayEnvironment.Live ? "tp_live_" : "tp_test_";

    /// <summary>The API's name of an environment: <c>live</c> or <c>sandbox</c>.</summary>
    public static string Id(this TwoPayEnvironment environment) =>
        environment == TwoPayEnvironment.Live ? "live" : "sandbox";

    /// <summary>The environment a key's prefix names, or null.</summary>
    public static TwoPayEnvironment? FromKey(string apiKey)
    {
        if (apiKey.StartsWith("tp_live_", StringComparison.Ordinal)) return TwoPayEnvironment.Live;
        if (apiKey.StartsWith("tp_test_", StringComparison.Ordinal)) return TwoPayEnvironment.Sandbox;
        return null;
    }
}
