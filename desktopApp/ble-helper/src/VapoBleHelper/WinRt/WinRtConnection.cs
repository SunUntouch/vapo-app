using System.Runtime.InteropServices.WindowsRuntime;
using VapoBleHelper.Cleanup;
using VapoBleHelper.Dispatch;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.GenericAttributeProfile;
using Windows.Foundation;

namespace VapoBleHelper.WinRt
{
	/// <summary>
	/// One open GATT connection: the device, its session (kept with <c>MaintainConnection</c>), every discovered
	/// service and the characteristics by UUID. WinRT only drops the link once every one of these objects is
	/// disposed, so <see cref="CloseAsync"/> releases all of them.
	/// </summary>
	internal sealed class WinRtConnection
	{
		/// <summary>The connected device.</summary>
		private readonly BluetoothLEDevice device;

		/// <summary>The GATT session that keeps the link up.</summary>
		private readonly GattSession session;

		/// <summary>The wish for a short radio interval while the connection is being set up.</summary>
		private readonly FastInterval fastInterval;

		/// <summary>Every discovered service; each one holds a reference to the link.</summary>
		private readonly IReadOnlyList<GattDeviceService> services;

		/// <summary>Characteristics by UUID (the first one wins if a UUID occurs in two services).</summary>
		private readonly Dictionary<Guid, GattCharacteristic> characteristics;

		/// <summary>Characteristics with a <see cref="GattCharacteristic.ValueChanged"/> handler attached.</summary>
		private readonly HashSet<GattCharacteristic> subscribed = [];

		/// <summary>Receives notifications.</summary>
		private readonly IBleEventSink events;

		/// <summary>Called once when the device drops the link by itself.</summary>
		private readonly Action<WinRtConnection> onLinkLost;

		/// <summary>Cached handler delegate so it can be detached again.</summary>
		private readonly TypedEventHandler<GattCharacteristic, GattValueChangedEventArgs> valueChangedHandler;

		/// <summary>Cached handler delegate so it can be detached again.</summary>
		private readonly TypedEventHandler<BluetoothLEDevice, object> connectionStatusHandler;

		/// <summary>Set once <see cref="CloseAsync"/> ran.</summary>
		private bool closed;

		/// <summary>Creates the connection from discovered objects; see <see cref="OpenAsync"/>.</summary>
		/// <param name="address">The device address.</param>
		/// <param name="addressType">Public or random.</param>
		/// <param name="device">The device.</param>
		/// <param name="session">The GATT session.</param>
		/// <param name="fastInterval">The wish for a short radio interval.</param>
		/// <param name="services">Every discovered service.</param>
		/// <param name="characteristics">Characteristics by UUID.</param>
		/// <param name="events">Receives notifications.</param>
		/// <param name="onLinkLost">Called when the link drops by itself.</param>
		private WinRtConnection(ulong address, BluetoothAddressType addressType, BluetoothLEDevice device, GattSession session, FastInterval fastInterval, IReadOnlyList<GattDeviceService> services, Dictionary<Guid, GattCharacteristic> characteristics, IBleEventSink events, Action<WinRtConnection> onLinkLost)
		{
			Address = address;
			AddressType = addressType;
			this.device = device;
			this.session = session;
			this.fastInterval = fastInterval;
			this.services = services;
			this.characteristics = characteristics;
			this.events = events;
			this.onLinkLost = onLinkLost;
			valueChangedHandler = OnValueChanged;
			connectionStatusHandler = OnConnectionStatusChanged;
		}

		/// <summary>The device address.</summary>
		public ulong Address { get; }

		/// <summary>The address type the connection was opened with.</summary>
		public BluetoothAddressType AddressType { get; }

		/// <summary>Every characteristic UUID, in discovery order.</summary>
		public IReadOnlyList<Guid> CharacteristicUuids => [.. characteristics.Keys];

		/// <summary>Whether WinRT reports the link as connected right now.</summary>
		public bool IsConnected => device.ConnectionStatus == BluetoothConnectionStatus.Connected;

		/// <summary>
		/// Opens the device with the given address type, starts a session with <c>MaintainConnection</c> and
		/// discovers services and characteristics uncached. On any failure everything opened so far is released, also
		/// what an operation returns only after it was given up.
		/// </summary>
		/// <param name="address">The device address.</param>
		/// <param name="addressType">Public or random, as seen in the advertisement.</param>
		/// <param name="events">Receives notifications.</param>
		/// <param name="onLinkLost">Called when the link drops by itself.</param>
		/// <param name="log">Free text log.</param>
		/// <param name="cancellation">Cancels the discovery (connect timeout).</param>
		/// <returns>The open connection; <see cref="StartWatching"/> still has to be called.</returns>
		public static async Task<WinRtConnection> OpenAsync(ulong address, BluetoothAddressType addressType, IBleEventSink events, Action<WinRtConnection> onLinkLost, TextWriter log, CancellationToken cancellation)
		{
			var device = await LateResult.WaitOrReleaseAsync(BluetoothLEDevice.FromBluetoothAddressAsync(address, addressType).AsTask(), late => late?.Dispose(), cancellation)
				?? throw new BleException("device not found");
			GattSession? session = null;
			var fastInterval = FastInterval.Request(device, log);
			var services = new List<GattDeviceService>();
			try
			{
				session = await LateResult.WaitOrReleaseAsync(GattSession.FromDeviceIdAsync(device.BluetoothDeviceId).AsTask(), late => late?.Dispose(), cancellation);
				session.MaintainConnection = true;

				var servicesResult = await LateResult.WaitOrReleaseAsync(device.GetGattServicesAsync(BluetoothCacheMode.Uncached).AsTask(), ReleaseLate, cancellation);
				if (servicesResult.Services is not null)
					services.AddRange(servicesResult.Services);
				GattErrors.ThrowIfFailed(servicesResult.Status, servicesResult.ProtocolError);

				var characteristics = new Dictionary<Guid, GattCharacteristic>();
				foreach (var service in services)
				{
					var result = await service.GetCharacteristicsAsync(BluetoothCacheMode.Uncached).AsTask(cancellation);
					if (result.Status != GattCommunicationStatus.Success)
					{
						// Windows guards some system services (e.g. HID); skipping them matches what Android exposes.
						log.WriteLine($"service {service.Uuid}: {GattErrors.Describe(result.Status, result.ProtocolError)}, skipped");
						continue;
					}
					foreach (var characteristic in result.Characteristics)
						characteristics.TryAdd(characteristic.Uuid, characteristic);
				}

				fastInterval.ReleaseLater();
				return new WinRtConnection(address, addressType, device, session, fastInterval, services, characteristics, events, onLinkLost);
			}
			catch
			{
				await LinkRelease.RunAsync(ReleaseSteps(device, session, fastInterval, services), log);
				throw;
			}
		}

		/// <summary>Starts watching the link state; call after the connection is registered.</summary>
		public void StartWatching() => device.ConnectionStatusChanged += connectionStatusHandler;

		/// <summary>Looks up a characteristic.</summary>
		/// <param name="uuid">The characteristic UUID.</param>
		/// <returns>The characteristic.</returns>
		public GattCharacteristic GetCharacteristic(Guid uuid) =>
			characteristics.TryGetValue(uuid, out var characteristic) ? characteristic : throw new BleException("unknown characteristic");

		/// <summary>Reads a characteristic uncached.</summary>
		/// <param name="uuid">The characteristic UUID.</param>
		/// <returns>The value.</returns>
		public async Task<byte[]> ReadAsync(Guid uuid)
		{
			var result = await GetCharacteristic(uuid).ReadValueAsync(BluetoothCacheMode.Uncached);
			GattErrors.ThrowIfFailed(result.Status, result.ProtocolError);
			return result.Value?.ToArray() ?? [];
		}

		/// <summary>Writes a characteristic.</summary>
		/// <param name="uuid">The characteristic UUID.</param>
		/// <param name="value">The bytes.</param>
		/// <param name="withResponse">Whether to wait for the write response.</param>
		/// <returns>A task that completes when the write is done.</returns>
		public async Task WriteAsync(Guid uuid, byte[] value, bool withResponse)
		{
			var option = withResponse ? GattWriteOption.WriteWithResponse : GattWriteOption.WriteWithoutResponse;
			var result = await GetCharacteristic(uuid).WriteValueWithResultAsync(value.AsBuffer(), option);
			GattErrors.ThrowIfFailed(result.Status, result.ProtocolError);
		}

		/// <summary>
		/// Subscribes to notifications (indications if notify is not supported): the handler is attached first,
		/// then the CCCD is written, so the first value is not lost.
		/// </summary>
		/// <param name="uuid">The characteristic UUID.</param>
		/// <returns>A task that completes when the CCCD write is done.</returns>
		public async Task SubscribeAsync(Guid uuid)
		{
			var characteristic = GetCharacteristic(uuid);
			var properties = characteristic.CharacteristicProperties;
			GattClientCharacteristicConfigurationDescriptorValue descriptorValue;
			if ((properties & GattCharacteristicProperties.Notify) != 0)
				descriptorValue = GattClientCharacteristicConfigurationDescriptorValue.Notify;
			else if ((properties & GattCharacteristicProperties.Indicate) != 0)
				descriptorValue = GattClientCharacteristicConfigurationDescriptorValue.Indicate;
			else
				throw new BleException("notify not supported");

			lock (subscribed)
			{
				if (closed)
					throw new BleException("not connected");
				if (subscribed.Add(characteristic))
					characteristic.ValueChanged += valueChangedHandler;
			}

			var result = await characteristic.WriteClientCharacteristicConfigurationDescriptorWithResultAsync(descriptorValue);
			GattErrors.ThrowIfFailed(result.Status, result.ProtocolError);
		}

		/// <summary>Detaches every handler and closes services, session and device, which drops the link. Never throws.</summary>
		/// <param name="log">Free text log.</param>
		/// <returns>Whether everything was released without a problem.</returns>
		public async Task<bool> CloseAsync(TextWriter log)
		{
			GattCharacteristic[] watched;
			lock (subscribed)
			{
				if (closed)
					return true;
				closed = true;
				watched = [.. subscribed];
				subscribed.Clear();
			}
			var steps = new List<(string Name, Action Run)> { ("status handler", () => device.ConnectionStatusChanged -= connectionStatusHandler) };
			foreach (var characteristic in watched)
				steps.Add(("notification handler", () => characteristic.ValueChanged -= valueChangedHandler));
			steps.AddRange(ReleaseSteps(device, session, fastInterval, services));
			return await LinkRelease.RunAsync(steps, log);
		}

		/// <summary>The steps that release services, session and device.</summary>
		/// <param name="device">The device.</param>
		/// <param name="session">The session, if one was opened.</param>
		/// <param name="fastInterval">The wish for a short radio interval.</param>
		/// <param name="services">The services opened so far.</param>
		/// <returns>Name and action of each step, in order.</returns>
		private static IEnumerable<(string Name, Action Run)> ReleaseSteps(BluetoothLEDevice device, GattSession? session, FastInterval fastInterval, IEnumerable<GattDeviceService> services)
		{
			// First, so Windows does not bring the link back while the rest is being released
			if (session is not null)
				yield return ("MaintainConnection", () => session.MaintainConnection = false);
			foreach (var service in services)
				yield return ("service", service.Dispose);
			if (session is not null)
				yield return ("session", session.Dispose);
			yield return ("fast interval", fastInterval.Release);
			yield return ("device", device.Dispose);
		}

		/// <summary>Closes the services of a discovery that was given up.</summary>
		/// <param name="late">The late result.</param>
		private static void ReleaseLate(GattDeviceServicesResult late)
		{
			foreach (var service in late.Services ?? [])
				service.Dispose();
		}

		/// <summary>Forwards a notification or indication.</summary>
		/// <param name="sender">The characteristic.</param>
		/// <param name="args">The new value.</param>
		private void OnValueChanged(GattCharacteristic sender, GattValueChangedEventArgs args) =>
			events.OnNotification(Address, sender.Uuid, args.CharacteristicValue?.ToArray() ?? []);

		/// <summary>Reports a link loss; the backend then releases this connection.</summary>
		/// <param name="sender">The device.</param>
		/// <param name="args">Unused.</param>
		private void OnConnectionStatusChanged(BluetoothLEDevice sender, object args)
		{
			if (sender.ConnectionStatus == BluetoothConnectionStatus.Disconnected)
				onLinkLost(this);
		}
	}
}
