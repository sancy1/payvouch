using System.Diagnostics;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace PayVouch.Core.Security;

/// <summary>
/// Wrapper for sensitive personal data (payee names, references). Prints and serialises as redacted;
/// exposure requires an explicit <see cref="Reveal"/> call.
/// Register <see cref="SensitiveJsonConverterFactory"/> in JsonSerializerOptions to make serialisation throw.
/// </summary>
[DebuggerDisplay("[REDACTED]")]
public sealed class Sensitive<T> : IEquatable<Sensitive<T>>
{
    private readonly T _value;

    public Sensitive(T value) => _value = value ?? throw new ArgumentNullException(nameof(value));

    public override string ToString() => "[REDACTED]";

    /// <summary>Explicit, searchable exposure.</summary>
    public T Reveal() => _value;

    public bool Equals(Sensitive<T>? other) => other is not null && EqualityComparer<T>.Default.Equals(_value, other._value);
    public override bool Equals(object? obj) => obj is Sensitive<T> other && Equals(other);
    public override int GetHashCode() => _value?.GetHashCode() ?? 0;
}

/// <summary>Makes serialisation of any Sensitive&lt;T&gt; throw. Register in JsonSerializerOptions.</summary>
public sealed class SensitiveJsonConverterFactory : JsonConverterFactory
{
    public override bool CanConvert(Type typeToConvert) =>
        typeToConvert.IsGenericType && typeToConvert.GetGenericTypeDefinition() == typeof(Sensitive<>);

    public override JsonConverter CreateConverter(Type typeToConvert, JsonSerializerOptions options) =>
        (JsonConverter)Activator.CreateInstance(
            typeof(ThrowingConverter<>).MakeGenericType(typeToConvert.GetGenericArguments()[0]))!;

    private sealed class ThrowingConverter<T> : JsonConverter<Sensitive<T>>
    {
        public override Sensitive<T> Read(ref Utf8JsonReader reader, Type typeToConvert, JsonSerializerOptions options) =>
            throw new InvalidOperationException("Sensitive<T> cannot be deserialised.");

        public override void Write(Utf8JsonWriter writer, Sensitive<T> value, JsonSerializerOptions options) =>
            throw new InvalidOperationException("Sensitive<T> cannot be serialised; it would leak personal data.");
    }
}
