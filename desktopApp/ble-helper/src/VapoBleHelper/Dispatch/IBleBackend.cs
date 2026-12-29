namespace VapoBleHelper.Dispatch
{
	/// <summary>
	/// The radio side of the helper. Production uses the WinRT implementation; tests use a fake, so the
	/// dispatcher and the protocol can be tested without Bluetooth hardware.
	/// Methods report expected failures (not connected, GATT errors, timeouts) as <see cref="BleException"/>.
	/// </summary>
	internal interface IBleBackend
	{
		/// <summary>Whether a Bluetooth adapter is present and its radio is on.</summary>
		/// <returns><see langword="true"/> when the radio is on.</returns>
		Task<bool> IsAdapterOnAsync();

		/// <summary>Starts an active scan; a second call while scanning does nothing.</summary>
		void StartScan();

		/// <summary>Stops the scan; does nothing when not scanning.</summary>
		void StopScan();

		/// <summary>Connects and discovers all services and characteristics uncached.</summary>
		/// <param name="address">The device address.</param>
		/// <param name="cancellation">Cancelled when the connect times out.</param>
		/// <returns>Every characteristic UUID of the device.</returns>
		Task<IReadOnlyList<Guid>> ConnectAsync(ulong address, CancellationToken cancellation);

		/// <summary>Closes the connection and releases every WinRT object; fine when not connected.</summary>
		/// <param name="address">The device address.</param>
		/// <returns>A task that completes when everything is released.</returns>
		Task DisconnectAsync(ulong address);

		/// <summary>Reads a characteristic uncached.</summary>
		/// <param name="address">The device address.</param>
		/// <param name="uuid">The characteristic UUID.</param>
		/// <returns>The value.</returns>
		Task<byte[]> ReadAsync(ulong address, Guid uuid);

		/// <summary>Writes a characteristic.</summary>
		/// <param name="address">The device address.</param>
		/// <param name="uuid">The characteristic UUID.</param>
		/// <param name="value">The bytes to write.</param>
		/// <param name="withResponse">Whether to wait for the device's write response.</param>
		/// <returns>A task that completes when the write is done.</returns>
		Task WriteAsync(ulong address, Guid uuid, byte[] value, bool withResponse);

		/// <summary>Subscribes to notifications, or to indications when notify is not supported.</summary>
		/// <param name="address">The device address.</param>
		/// <param name="uuid">The characteristic UUID.</param>
		/// <returns>A task that completes when the subscription is active.</returns>
		Task SubscribeAsync(ulong address, Guid uuid);

		/// <summary>Stops the scan and disconnects every device (on <c>quit</c> or when stdin closes).</summary>
		/// <returns>A task that completes when everything is released.</returns>
		Task ShutdownAsync();
	}

	/// <summary>Receives what the backend observes on its own: adverts, notifications, link and radio changes.</summary>
	internal interface IBleEventSink
	{
		/// <summary>An advertisement arrived during a scan.</summary>
		/// <param name="address">The device address.</param>
		/// <param name="name">The advertised name, <see langword="null"/> when unknown.</param>
		/// <param name="rssi">Signal strength in dBm.</param>
		void OnAdvertisement(ulong address, string? name, int rssi);

		/// <summary>A notification or indication arrived.</summary>
		/// <param name="address">The device address.</param>
		/// <param name="uuid">The characteristic UUID.</param>
		/// <param name="value">The value.</param>
		void OnNotification(ulong address, Guid uuid, byte[] value);

		/// <summary>The link state of a device changed.</summary>
		/// <param name="address">The device address.</param>
		/// <param name="connected">Whether the device is connected now.</param>
		void OnConnectionChanged(ulong address, bool connected);

		/// <summary>The radio was switched on or off.</summary>
		/// <param name="on">Whether the radio is on now.</param>
		void OnAdapterChanged(bool on);
	}

	/// <summary>An expected BLE failure; its message goes to the app as the <c>error</c> text.</summary>
	/// <param name="message">Short English error text, for example <c>"not connected"</c>.</param>
	internal sealed class BleException(string message) : Exception(message)
	{
	}
}
