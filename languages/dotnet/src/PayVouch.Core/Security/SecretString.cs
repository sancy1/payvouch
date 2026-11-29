using System.Diagnostics;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace PayVouch.Core.Security;

/// <summary>
/// A secret value that never prints, serialises or debugs its content.
/// Exposure requires an explicit, searchable <see cref="Reveal"/> call.
/// Memory wiping is best-effort only: .NET strings are immutable and the runtime
/// may keep copies; do not rely on wiping for security (see docs/security/invariants.md INV-18).
/// </summary>
[JsonConverter(typeof(SecretStringJsonConverter))]
[DebuggerDisplay("[REDACTED]")]
public sealed class SecretString : IEquatable<SecretString>
{
    private readonly string _value;

    public SecretString(string value) => _value = value ?? throw new ArgumentNullException(nameof(value));

    public override string ToString() => "[REDACTED]";

    /// <summary>Explicit, searchable exposure. Every call site is auditable by searching for Reveal(.</summary>
    public string Reveal() => _value;

    public bool Equals(SecretString? other) => other is not null && _value == other._value;
    public override bool Equals(object? obj) => Equals(obj as SecretString);
    public override int GetHashCode() => _value.GetHashCode(StringComparison.Ordinal);
    public static bool operator ==(SecretString? a, SecretString? b) => a is null ? b is null : a.Equals(b);
    public static bool operator !=(SecretString? a, SecretString? b) => !(a == b);

    private sealed class SecretStringJsonConverter : JsonConverter<SecretString>
    {
        public override SecretString Read(ref Utf8JsonReader reader, Type typeToConvert, JsonSerializerOptions options) =>
            throw new InvalidOperationException("SecretString cannot be deserialised; load it from ISecretSource.");

        public override void Write(Utf8JsonWriter writer, SecretString value, JsonSerializerOptions options) =>
            throw new InvalidOperationException("SecretString cannot be serialised; it would leak a secret.");
    }
}
