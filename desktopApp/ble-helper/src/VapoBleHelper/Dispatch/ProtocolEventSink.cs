using VapoBleHelper.Protocol;

namespace VapoBleHelper.Dispatch
{
	/// <summary>Turns backend observations into protocol event lines.</summary>
	/// <param name="output">Where the event lines go.</param>
	internal sealed class ProtocolEventSink(IProtocolOutput output) : IBleEventSink
	{
		/// <inheritdoc/>
		public void OnAdvertisement(ulong address, string? name, int rssi) =>
			output.WriteEvent(new AdvertisementEvent { Address = BleAddress.Format(address), Name = name, Rssi = rssi });

		/// <inheritdoc/>
		public void OnNotification(ulong address, Guid uuid, byte[] value) =>
			output.WriteEvent(new NotificationEvent { Address = BleAddress.Format(address), Uuid = BleUuid.Format(uuid), Value = Convert.ToBase64String(value) });

		/// <inheritdoc/>
		public void OnConnectionChanged(ulong address, bool connected) =>
			output.WriteEvent(new ConnectionEvent { Address = BleAddress.Format(address), State = connected ? "Connected" : "Disconnected" });

		/// <inheritdoc/>
		public void OnAdapterChanged(bool on) => output.WriteEvent(new AdapterEvent { On = on });
	}
}
