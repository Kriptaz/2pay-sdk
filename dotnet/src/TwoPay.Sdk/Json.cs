using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Reflection;
using System.Runtime.Serialization;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace TwoPay.Sdk;

/// <summary>The API's text values of the SDK's enums (<see cref="EnumMemberAttribute"/>).</summary>
public static class EnumValues
{
    private static readonly ConcurrentDictionary<Type, (Dictionary<string, object> ByValue, Dictionary<object, string> ByMember)> Maps = new();

    private static (Dictionary<string, object> ByValue, Dictionary<object, string> ByMember) Map(Type type) =>
        Maps.GetOrAdd(type, static t =>
        {
            var byValue = new Dictionary<string, object>(StringComparer.Ordinal);
            var byMember = new Dictionary<object, string>();
            foreach (var field in t.GetFields(BindingFlags.Public | BindingFlags.Static))
            {
                var value = field.GetCustomAttribute<EnumMemberAttribute>()?.Value;
                if (value is null) continue; // Unknown has none
                var member = field.GetValue(null)!;
                byValue[value] = member;
                byMember[member] = value;
            }
            return (byValue, byMember);
        });

    /// <summary>The member for an API value; the enum's <c>Unknown</c> (0) for one this SDK does not know.</summary>
    public static T Parse<T>(string? value) where T : struct, Enum =>
        value is not null && Map(typeof(T)).ByValue.TryGetValue(value, out var member) ? (T)member : default;

    /// <summary>The API's value of a member, e.g. <c>pending_payment</c>.</summary>
    /// <exception cref="ArgumentException">For <c>Unknown</c>, which has no API value.</exception>
    public static string ToApiValue<T>(this T member) where T : struct, Enum =>
        Map(typeof(T)).ByMember.TryGetValue(member, out var value)
            ? value
            : throw new ArgumentException($"{typeof(T).Name}.{member} has no API value", nameof(member));

    /// <summary>Every API value of an enum, in declaration order.</summary>
    public static IReadOnlyList<string> All<T>() where T : struct, Enum
    {
        var values = new List<string>();
        foreach (var field in typeof(T).GetFields(BindingFlags.Public | BindingFlags.Static))
        {
            var value = field.GetCustomAttribute<EnumMemberAttribute>()?.Value;
            if (value is not null) values.Add(value);
        }
        return values;
    }
}

/// <summary>Reads and writes the SDK's enums by their API values; an unknown value reads as <c>Unknown</c>.</summary>
internal sealed class ApiEnumConverterFactory : JsonConverterFactory
{
    public override bool CanConvert(Type typeToConvert) =>
        typeToConvert.IsEnum && typeToConvert.Namespace == typeof(ApiEnumConverterFactory).Namespace;

    public override JsonConverter CreateConverter(Type typeToConvert, JsonSerializerOptions options) =>
        (JsonConverter)Activator.CreateInstance(typeof(ApiEnumConverter<>).MakeGenericType(typeToConvert))!;

    private sealed class ApiEnumConverter<T> : JsonConverter<T> where T : struct, Enum
    {
        public override T Read(ref Utf8JsonReader reader, Type typeToConvert, JsonSerializerOptions options) =>
            reader.TokenType == JsonTokenType.String ? EnumValues.Parse<T>(reader.GetString()) : default;

        public override void Write(Utf8JsonWriter writer, T value, JsonSerializerOptions options) =>
            writer.WriteStringValue(value.ToApiValue());
    }
}

/// <summary>The SDK's JSON settings: camelCase, nulls left out, decimals read from the API's strings.</summary>
internal static class Json
{
    public static readonly JsonSerializerOptions Options = new(JsonSerializerDefaults.Web)
    {
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
        NumberHandling = JsonNumberHandling.AllowReadingFromString,
        Converters = { new ApiEnumConverterFactory() },
    };
}
