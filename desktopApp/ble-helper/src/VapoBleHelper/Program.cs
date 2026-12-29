using System.Runtime.InteropServices;
using System.Text;
using VapoBleHelper.Dispatch;
using VapoBleHelper.Protocol;
using VapoBleHelper.WinRt;

namespace VapoBleHelper
{
	/// <summary>
	/// Entry point: reads JSON request lines from stdin, writes replies and events to stdout, logs to stderr.
	/// See PROTOCOL.md. Exits after <c>quit</c> or when stdin closes, in both cases after disconnecting everything.
	/// </summary>
	internal static class Program
	{
		/// <summary>How long the final cleanup may take when stdin closed.</summary>
		private static readonly TimeSpan ShutdownTimeout = TimeSpan.FromSeconds(5);

		/// <summary>
		/// Windows ends programs with a high level first when the user logs off or shuts down; every program starts
		/// with 0x280. Below that the app comes first: it needs a living helper to switch pump and heater off
		/// (inbox/vapo-app#137).
		/// </summary>
		private const uint ShutdownAfterTheApp = 0x180;

		/// <summary>Sets when Windows ends this process at logoff and shutdown.</summary>
		/// <param name="level">Programs with a higher level are ended first.</param>
		/// <param name="flags">0 = the usual behaviour.</param>
		/// <returns>0 on failure.</returns>
		[DllImport("kernel32.dll")]
		private static extern int SetProcessShutdownParameters(uint level, uint flags);

		/// <summary>Runs the helper.</summary>
		/// <returns>The exit code, always 0.</returns>
		public static async Task<int> Main()
		{
			var utf8 = new UTF8Encoding(encoderShouldEmitUTF8Identifier: false);
			var log = TextWriter.Synchronized(new StreamWriter(Console.OpenStandardError(), utf8) { AutoFlush = true });
			var stdout = new StreamWriter(Console.OpenStandardOutput(), utf8) { AutoFlush = false };
			using var stdin = new StreamReader(Console.OpenStandardInput(), utf8);

			if (SetProcessShutdownParameters(ShutdownAfterTheApp, 0) == 0)
				log.WriteLine("could not set the shutdown order");

			var output = new ProtocolWriter(stdout);
			var events = new ProtocolEventSink(output);
			var backend = new WinRtBleBackend(events, log);
			await backend.InitializeAsync();
			var dispatcher = new RequestDispatcher(backend, output, events, log);
			log.WriteLine($"VapoBleHelper {RequestDispatcher.HelperVersion} ready (protocol {RequestDispatcher.ProtocolVersion})");

			while (true)
			{
				var lineTask = stdin.ReadLineAsync();
				var finished = await Task.WhenAny(lineTask, dispatcher.QuitRequested);
				if (finished == dispatcher.QuitRequested)
					return 0;
				var line = await lineTask;
				if (line is null)
					break;
				_ = dispatcher.HandleLineAsync(line);
			}

			log.WriteLine("stdin closed, shutting down");
			try
			{
				await backend.ShutdownAsync().WaitAsync(ShutdownTimeout);
			}
			catch (Exception exception)
			{
				log.WriteLine("shutdown failed: " + exception.Message);
			}
			return 0;
		}
	}
}
