using System.Runtime.Versioning;
using Windows.Devices.Bluetooth;

namespace VapoBleHelper.WinRt
{
	/// <summary>
	/// Asks Windows for a short radio interval while a connection is being set up (inbox/vapo-app#165). Discovery is
	/// one question after the other, each waiting for the next radio slot: at the 60 ms Windows uses by itself the
	/// Volcano Hybrid (57 characteristics) took 8.4 s, at 15 ms 2.4 s (measured 2026-12-29).
	/// The wish ends soon after, because a short interval costs battery and the Venty runs on one.
	/// Needs Windows 11; on Windows 10 nothing is asked and connecting takes as long as before.
	/// </summary>
	internal sealed class FastInterval
	{
		/// <summary>Long enough for the first reads and subscriptions of the app after connecting.</summary>
		private static readonly TimeSpan HoldAfterConnect = TimeSpan.FromSeconds(5);

		/// <summary>The open request; <see langword="null"/> when there is none (any more).</summary>
		private IDisposable? request;

		/// <summary>Wraps a request.</summary>
		/// <param name="request">The open request, if Windows took one.</param>
		private FastInterval(IDisposable? request) => this.request = request;

		/// <summary>Asks for the short interval. Never throws: without it connecting only takes longer.</summary>
		/// <param name="device">The device, connected or not yet.</param>
		/// <param name="log">Free text log.</param>
		/// <returns>The wish, to be released.</returns>
		public static FastInterval Request(BluetoothLEDevice device, TextWriter log)
		{
			if (!OperatingSystem.IsWindowsVersionAtLeast(10, 0, 22000))
				return new FastInterval(null);
			try
			{
				return new FastInterval(Ask(device, log));
			}
			catch (Exception exception)
			{
				log.WriteLine("asking for a short radio interval failed: " + exception.Message);
				return new FastInterval(null);
			}
		}

		/// <summary>Ends the wish a little after connecting; does not block.</summary>
		public void ReleaseLater() => _ = ReleaseAfterHoldAsync();

		/// <summary>Ends the wish now; Windows then picks the interval again. Safe to call more than once.</summary>
		public void Release() => Interlocked.Exchange(ref request, null)?.Dispose();

		/// <summary>Sends the request.</summary>
		/// <param name="device">The device.</param>
		/// <param name="log">Free text log.</param>
		/// <returns>The open request.</returns>
		[SupportedOSPlatform("windows10.0.22000.0")]
		private static IDisposable Ask(BluetoothLEDevice device, TextWriter log)
		{
			var request = device.RequestPreferredConnectionParameters(BluetoothLEPreferredConnectionParameters.ThroughputOptimized);
			if (request.Status != BluetoothLEPreferredConnectionParametersRequestStatus.Success)
				log.WriteLine("short radio interval: " + request.Status);
			return request;
		}

		/// <summary>Waits, then ends the wish. Never throws.</summary>
		/// <returns>A task that completes when the wish has ended.</returns>
		private async Task ReleaseAfterHoldAsync()
		{
			await Task.Delay(HoldAfterConnect);
			try
			{
				Release();
			}
			catch (Exception)
			{
				// The link is gone already, and the wish with it
			}
		}
	}
}
