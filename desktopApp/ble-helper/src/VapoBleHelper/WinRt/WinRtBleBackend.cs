using System.Collections.Concurrent;
using System.Diagnostics;
using VapoBleHelper.Dispatch;
using VapoBleHelper.Protocol;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Advertisement;
using Windows.Devices.Radios;

namespace VapoBleHelper.WinRt
{
	/// <summary>
	/// <see cref="IBleBackend"/> on WinRT <c>Windows.Devices.Bluetooth</c>: one advertisement watcher, any number
	/// of connections (one per address), and the radio state of the default adapter.
	/// </summary>
	/// <param name="events">Receives adverts, notifications, link and radio changes (from WinRT threads).</param>
	/// <param name="log">Free text log (stderr).</param>
	internal sealed class WinRtBleBackend(IBleEventSink events, TextWriter log) : IBleBackend
	{
		/// <summary>Guards <see cref="watcher"/>.</summary>
		private readonly Lock scanLock = new();

		/// <summary>Guards <see cref="radio"/> lookup (async, hence a semaphore).</summary>
		private readonly SemaphoreSlim radioGate = new(1, 1);

		/// <summary>Guards <see cref="lastRadioOn"/>.</summary>
		private readonly Lock radioStateLock = new();

		/// <summary>Address type per address as seen in adverts; S&amp;B devices use random static addresses.</summary>
		private readonly ConcurrentDictionary<ulong, BluetoothAddressType> addressTypes = new();

		/// <summary>
		/// Last non-empty name per address: in an active scan the name often comes only in the scan response,
		/// so plain adverts of the same device get the remembered name instead of <see langword="null"/>.
		/// </summary>
		private readonly ConcurrentDictionary<ulong, string> names = new();

		/// <summary>Open connections by address.</summary>
		private readonly ConcurrentDictionary<ulong, WinRtConnection> connections = new();

		/// <summary>One gate per address so connect, disconnect and link loss of one device never overlap.</summary>
		private readonly ConcurrentDictionary<ulong, SemaphoreSlim> lifecycleGates = new();

		/// <summary>The running watcher, <see langword="null"/> when not scanning.</summary>
		private BluetoothLEAdvertisementWatcher? watcher;

		/// <summary>The default adapter's radio, once found.</summary>
		private Radio? radio;

		/// <summary>Last reported radio state, to report only real changes.</summary>
		private bool lastRadioOn;

		/// <summary>Looks up the radio early so <c>adapter</c> events flow from the start.</summary>
		/// <returns>A task that completes when the lookup is done.</returns>
		public async Task InitializeAsync() => await GetRadioAsync();

		/// <inheritdoc/>
		public async Task<bool> IsAdapterOnAsync() => (await GetRadioAsync())?.State == RadioState.On;

		/// <inheritdoc/>
		public void StartScan()
		{
			lock (scanLock)
			{
				if (watcher is not null && watcher.Status == BluetoothLEAdvertisementWatcherStatus.Started)
					return;
				DetachWatcher();
				watcher = new BluetoothLEAdvertisementWatcher { ScanningMode = BluetoothLEScanningMode.Active };
				watcher.Received += OnAdvertisementReceived;
				watcher.Stopped += OnWatcherStopped;
				watcher.Start();
			}
		}

		/// <inheritdoc/>
		public void StopScan()
		{
			lock (scanLock)
				DetachWatcher();
		}

		/// <inheritdoc/>
		public async Task<IReadOnlyList<Guid>> ConnectAsync(ulong address, CancellationToken cancellation)
		{
			var gate = GateFor(address);
			await gate.WaitAsync(cancellation);
			try
			{
				if (connections.TryGetValue(address, out var existing))
				{
					if (existing.IsConnected)
					{
						Log($"connect {BleAddress.Format(address)}: still connected, keeping the link");
						events.OnConnectionChanged(address, true);
						return existing.CharacteristicUuids;
					}
					// Its link is gone and the loss not handled yet: "connected" would be a lie
					connections.TryRemove(address, out _);
					await existing.CloseAsync(log);
				}

				var currentRadio = await GetRadioAsync() ?? throw new BleException("no adapter");
				if (currentRadio.State != RadioState.On)
					throw new BleException("adapter off");

				BluetoothAddressType[] typesToTry = addressTypes.TryGetValue(address, out var knownType)
					? [knownType]
					: [BluetoothAddressType.Random, BluetoothAddressType.Public];

				var startedAt = Stopwatch.GetTimestamp();
				WinRtConnection? connection = null;
				for (var index = 0; connection is null; index++)
				{
					try
					{
						connection = await WinRtConnection.OpenAsync(address, typesToTry[index], events, OnLinkLost, log, cancellation);
					}
					catch (BleException exception) when (index < typesToTry.Length - 1)
					{
						Log($"connect {BleAddress.Format(address)} as {typesToTry[index]}: {exception.Message}, trying {typesToTry[index + 1]}");
					}
				}

				// The dispatcher may have given up already (timeout): then nobody may own this link.
				if (cancellation.IsCancellationRequested || !connection.IsConnected)
				{
					await connection.CloseAsync(log);
					cancellation.ThrowIfCancellationRequested();
					throw new BleException("GATT status: Unreachable");
				}

				connections[address] = connection;
				connection.StartWatching();
				Log($"connect {BleAddress.Format(address)}: connected as {connection.AddressType} after {Seconds(startedAt)} s");
				events.OnConnectionChanged(address, true);
				if (!connection.IsConnected)
					OnLinkLost(connection);
				return connection.CharacteristicUuids;
			}
			finally
			{
				gate.Release();
			}
		}

		/// <inheritdoc/>
		public async Task DisconnectAsync(ulong address)
		{
			var gate = GateFor(address);
			await gate.WaitAsync();
			try
			{
				if (!connections.TryRemove(address, out var connection))
				{
					Log($"disconnect {BleAddress.Format(address)}: was not connected");
					return;
				}
				var startedAt = Stopwatch.GetTimestamp();
				var clean = await connection.CloseAsync(log);
				Log($"disconnect {BleAddress.Format(address)}: released {(clean ? "everything" : "with problems")} after {Seconds(startedAt)} s");
				_ = WatchReleaseAsync(address, connection.AddressType);
			}
			finally
			{
				gate.Release();
			}
		}

		/// <inheritdoc/>
		public Task<byte[]> ReadAsync(ulong address, Guid uuid) => ConnectionFor(address).ReadAsync(uuid);

		/// <inheritdoc/>
		public Task WriteAsync(ulong address, Guid uuid, byte[] value, bool withResponse) => ConnectionFor(address).WriteAsync(uuid, value, withResponse);

		/// <inheritdoc/>
		public Task SubscribeAsync(ulong address, Guid uuid) => ConnectionFor(address).SubscribeAsync(uuid);

		/// <inheritdoc/>
		public async Task ShutdownAsync()
		{
			StopScan();
			foreach (var address in connections.Keys.ToArray())
				await DisconnectAsync(address);
		}

		/// <summary>
		/// Looks after a disconnect whether Windows really let go of the link and logs the answer. Only this tells a
		/// device that stays connected although everything here is released (inbox/vapo-app#114) from an app that did
		/// not ask to disconnect. Never throws.
		/// </summary>
		/// <param name="address">The device address.</param>
		/// <param name="addressType">Public or random.</param>
		/// <returns>A task that completes with the last look.</returns>
		private async Task WatchReleaseAsync(ulong address, BluetoothAddressType addressType)
		{
			try
			{
				// WinRT objects nobody closed, e.g. of an operation in progress, are only let go by the garbage
				// collector, and it hardly ever runs by itself in a process with so little to do
				GC.Collect();
				GC.WaitForPendingFinalizers();
				foreach (var delay in ReleaseLooks)
				{
					await Task.Delay(delay);
					// Connected again on purpose
					if (connections.ContainsKey(address))
						return;
					using var device = await BluetoothLEDevice.FromBluetoothAddressAsync(address, addressType);
					var held = device?.ConnectionStatus == BluetoothConnectionStatus.Connected;
					Log($"disconnect {BleAddress.Format(address)}: {delay.TotalSeconds:0} s later Windows says {(held ? "STILL CONNECTED" : "not connected")}");
					if (!held)
						return;
				}
			}
			catch (Exception exception)
			{
				Log("looking after a disconnect failed: " + exception.Message);
			}
		}

		/// <summary>Pauses before the looks of <see cref="WatchReleaseAsync"/>.</summary>
		private static readonly TimeSpan[] ReleaseLooks = [TimeSpan.FromSeconds(2), TimeSpan.FromSeconds(10), TimeSpan.FromSeconds(60)];

		/// <summary>Seconds since <paramref name="startedAt"/> for the log.</summary>
		/// <param name="startedAt">A <see cref="Stopwatch"/> timestamp.</param>
		/// <returns>The time with one decimal.</returns>
		private static string Seconds(long startedAt) => Stopwatch.GetElapsedTime(startedAt).TotalSeconds.ToString("0.0");

		/// <summary>Returns the lifecycle gate of an address.</summary>
		/// <param name="address">The device address.</param>
		/// <returns>The gate.</returns>
		private SemaphoreSlim GateFor(ulong address) => lifecycleGates.GetOrAdd(address, _ => new SemaphoreSlim(1, 1));

		/// <summary>Returns the open connection of an address.</summary>
		/// <param name="address">The device address.</param>
		/// <returns>The connection.</returns>
		private WinRtConnection ConnectionFor(ulong address) =>
			connections.TryGetValue(address, out var connection) ? connection : throw new BleException("not connected");

		/// <summary>
		/// The device dropped the link by itself. The helper never reconnects (the app owns that), so the
		/// connection is released at once, which also stops <c>MaintainConnection</c> from bringing it back.
		/// </summary>
		/// <param name="connection">The connection that lost its link.</param>
		private void OnLinkLost(WinRtConnection connection) => _ = ReleaseLostLinkAsync(connection);

		/// <summary>Releases a lost connection unless a disconnect or reconnect replaced it meanwhile.</summary>
		/// <param name="connection">The connection that lost its link.</param>
		/// <returns>A task that completes when the connection is released.</returns>
		private async Task ReleaseLostLinkAsync(WinRtConnection connection)
		{
			try
			{
				var gate = GateFor(connection.Address);
				await gate.WaitAsync();
				try
				{
					if (!connections.TryRemove(new KeyValuePair<ulong, WinRtConnection>(connection.Address, connection)))
						return;
					await connection.CloseAsync(log);
				}
				finally
				{
					gate.Release();
				}
				Log($"link lost: {BleAddress.Format(connection.Address)}");
				events.OnConnectionChanged(connection.Address, false);
			}
			catch (Exception exception)
			{
				Log("releasing a lost link failed: " + exception);
			}
		}

		/// <summary>Stops and forgets the current watcher. Caller holds <see cref="scanLock"/>.</summary>
		private void DetachWatcher()
		{
			if (watcher is null)
				return;
			watcher.Received -= OnAdvertisementReceived;
			watcher.Stopped -= OnWatcherStopped;
			try
			{
				watcher.Stop();
			}
			catch (Exception exception)
			{
				Log("stopping the scan failed: " + exception.Message);
			}
			watcher = null;
		}

		/// <summary>Remembers address type and name, then forwards the advert.</summary>
		/// <param name="sender">The watcher.</param>
		/// <param name="args">The advertisement.</param>
		private void OnAdvertisementReceived(BluetoothLEAdvertisementWatcher sender, BluetoothLEAdvertisementReceivedEventArgs args)
		{
			try
			{
				var address = args.BluetoothAddress;
				addressTypes[address] = args.BluetoothAddressType;
				var name = args.Advertisement.LocalName;
				if (string.IsNullOrEmpty(name))
					name = names.GetValueOrDefault(address);
				else
					names[address] = name;
				events.OnAdvertisement(address, name, args.RawSignalStrengthInDBm);
			}
			catch (Exception exception)
			{
				Log("advert handling failed: " + exception);
			}
		}

		/// <summary>The watcher stopped (by us, or because the radio went off): forget it so a new scan can start.</summary>
		/// <param name="sender">The watcher.</param>
		/// <param name="args">Why it stopped.</param>
		private void OnWatcherStopped(BluetoothLEAdvertisementWatcher sender, BluetoothLEAdvertisementWatcherStoppedEventArgs args)
		{
			Log("scan stopped: " + args.Error);
			lock (scanLock)
			{
				if (watcher != sender)
					return;
				watcher.Received -= OnAdvertisementReceived;
				watcher.Stopped -= OnWatcherStopped;
				watcher = null;
			}
		}

		/// <summary>Finds the default adapter's radio once and starts watching its state.</summary>
		/// <returns>The radio, or <see langword="null"/> when there is no BLE adapter.</returns>
		private async Task<Radio?> GetRadioAsync()
		{
			await radioGate.WaitAsync();
			try
			{
				if (radio is not null)
					return radio;
				var adapter = await BluetoothAdapter.GetDefaultAsync();
				if (adapter is null || !adapter.IsLowEnergySupported)
					return null;
				var found = await adapter.GetRadioAsync();
				if (found is null)
					return null;
				lock (radioStateLock)
					lastRadioOn = found.State == RadioState.On;
				found.StateChanged += OnRadioStateChanged;
				radio = found;
				return radio;
			}
			catch (Exception exception)
			{
				Log("adapter lookup failed: " + exception.Message);
				return null;
			}
			finally
			{
				radioGate.Release();
			}
		}

		/// <summary>Reports a real radio state change (WinRT also fires for repeated states).</summary>
		/// <param name="sender">The radio.</param>
		/// <param name="args">Unused.</param>
		private void OnRadioStateChanged(Radio sender, object args)
		{
			var on = sender.State == RadioState.On;
			lock (radioStateLock)
			{
				if (on == lastRadioOn)
					return;
				lastRadioOn = on;
			}
			events.OnAdapterChanged(on);
		}

		/// <summary>Writes one line to the free text log.</summary>
		/// <param name="message">The text.</param>
		private void Log(string message) => log.WriteLine(message);
	}
}
