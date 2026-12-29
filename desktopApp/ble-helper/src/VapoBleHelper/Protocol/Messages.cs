using System.Text.Json.Serialization;

namespace VapoBleHelper.Protocol
{
	/// <summary>
	/// One request line from the app. Every field is optional on the wire; the dispatcher checks which
	/// fields the operation needs.
	/// </summary>
	internal sealed class Request
	{
		/// <summary>Request id chosen by the app; the reply carries the same id.</summary>
		public long? Id { get; set; }

		/// <summary>Operation name, for example <c>"connect"</c>.</summary>
		public string? Op { get; set; }

		/// <summary>Device address <c>"AA:BB:CC:DD:EE:FF"</c> for device commands.</summary>
		public string? Address { get; set; }

		/// <summary>Characteristic UUID for read, write and notify.</summary>
		public string? Uuid { get; set; }

		/// <summary>Base64 encoded bytes for write.</summary>
		public string? Value { get; set; }

		/// <summary>Whether a write waits for the device's response.</summary>
		public bool? WithResponse { get; set; }
	}

	/// <summary>
	/// The reply to one request. Fields that are <see langword="null"/> are left out of the JSON line,
	/// so one type covers every operation.
	/// </summary>
	internal sealed class Reply
	{
		/// <summary>The id of the request this reply answers.</summary>
		[JsonPropertyOrder(-3)]
		public long Id { get; init; }

		/// <summary>Whether the request succeeded.</summary>
		[JsonPropertyOrder(-2)]
		public bool Ok { get; init; }

		/// <summary>Short English error text when <see cref="Ok"/> is <see langword="false"/>.</summary>
		[JsonPropertyOrder(-1)]
		public string? Error { get; init; }

		/// <summary>Helper version (reply to <c>hello</c>).</summary>
		public string? Version { get; init; }

		/// <summary>Protocol version (reply to <c>hello</c>).</summary>
		public int? Protocol { get; init; }

		/// <summary>Adapter state (reply to <c>adapter</c>).</summary>
		public bool? On { get; init; }

		/// <summary>All characteristic UUIDs of the device (reply to <c>connect</c>).</summary>
		public IReadOnlyList<string>? Characteristics { get; init; }

		/// <summary>Base64 encoded bytes (reply to <c>read</c>).</summary>
		public string? Value { get; init; }

		/// <summary>Creates a plain success reply.</summary>
		/// <param name="id">The request id.</param>
		/// <returns>A reply with <c>ok:true</c> and no further fields.</returns>
		public static Reply Success(long id) => new() { Id = id, Ok = true };

		/// <summary>Creates an error reply.</summary>
		/// <param name="id">The request id.</param>
		/// <param name="error">Short English error text.</param>
		/// <returns>A reply with <c>ok:false</c> and the error.</returns>
		public static Reply Failure(long id, string error) => new() { Id = id, Ok = false, Error = error };
	}

	/// <summary>Event: one advertisement seen during a scan.</summary>
	internal sealed class AdvertisementEvent
	{
		/// <summary>Always <c>"adv"</c>.</summary>
		[JsonPropertyOrder(-1)]
		public string Event => "adv";

		/// <summary>Device address <c>"AA:BB:CC:DD:EE:FF"</c>.</summary>
		public required string Address { get; init; }

		/// <summary>Advertised local name; written as JSON <c>null</c> when unknown.</summary>
		[JsonIgnore(Condition = JsonIgnoreCondition.Never)]
		public string? Name { get; init; }

		/// <summary>Signal strength in dBm.</summary>
		public required int Rssi { get; init; }
	}

	/// <summary>Event: a notification or indication arrived.</summary>
	internal sealed class NotificationEvent
	{
		/// <summary>Always <c>"notification"</c>.</summary>
		[JsonPropertyOrder(-1)]
		public string Event => "notification";

		/// <summary>Device address <c>"AA:BB:CC:DD:EE:FF"</c>.</summary>
		public required string Address { get; init; }

		/// <summary>Characteristic UUID.</summary>
		public required string Uuid { get; init; }

		/// <summary>Base64 encoded value.</summary>
		public required string Value { get; init; }
	}

	/// <summary>Event: the link state of a device changed.</summary>
	internal sealed class ConnectionEvent
	{
		/// <summary>Always <c>"connection"</c>.</summary>
		[JsonPropertyOrder(-1)]
		public string Event => "connection";

		/// <summary>Device address <c>"AA:BB:CC:DD:EE:FF"</c>.</summary>
		public required string Address { get; init; }

		/// <summary><c>"Connected"</c> or <c>"Disconnected"</c>.</summary>
		public required string State { get; init; }
	}

	/// <summary>Event: the Bluetooth radio was switched on or off.</summary>
	internal sealed class AdapterEvent
	{
		/// <summary>Always <c>"adapter"</c>.</summary>
		[JsonPropertyOrder(-1)]
		public string Event => "adapter";

		/// <summary>Whether the radio is on now.</summary>
		public required bool On { get; init; }
	}

	/// <summary>
	/// Source-generated JSON metadata for every protocol type (no reflection, safe for trimming).
	/// </summary>
	[JsonSourceGenerationOptions(
		PropertyNamingPolicy = JsonKnownNamingPolicy.CamelCase,
		DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
		NumberHandling = JsonNumberHandling.Strict)]
	[JsonSerializable(typeof(Request))]
	[JsonSerializable(typeof(Reply))]
	[JsonSerializable(typeof(AdvertisementEvent))]
	[JsonSerializable(typeof(NotificationEvent))]
	[JsonSerializable(typeof(ConnectionEvent))]
	[JsonSerializable(typeof(AdapterEvent))]
	internal sealed partial class ProtocolJsonContext : JsonSerializerContext
	{
	}
}
