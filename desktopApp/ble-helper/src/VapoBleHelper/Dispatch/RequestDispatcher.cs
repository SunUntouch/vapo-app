using VapoBleHelper.Protocol;

namespace VapoBleHelper.Dispatch
{
	/// <summary>
	/// Executes request lines against an <see cref="IBleBackend"/> and writes exactly one reply per request.
	/// Requests may overlap: <see cref="HandleLineAsync"/> runs synchronously only up to the backend's first
	/// await, so the caller can read the next line while a connect is still running, and backend calls keep the
	/// order the lines arrived in.
	/// </summary>
	internal sealed class RequestDispatcher
	{
		/// <summary>Helper version reported by <c>hello</c>.</summary>
		public const string HelperVersion = "1.0.0";

		/// <summary>Protocol version reported by <c>hello</c>.</summary>
		public const int ProtocolVersion = 1;

		/// <summary>Default connect timeout from the protocol.</summary>
		public static readonly TimeSpan DefaultConnectTimeout = TimeSpan.FromSeconds(15);

		/// <summary>Extra time a backend gets to honour the cancellation before the dispatcher stops waiting.</summary>
		private static readonly TimeSpan CancellationGrace = TimeSpan.FromSeconds(3);

		/// <summary>The radio side.</summary>
		private readonly IBleBackend backend;

		/// <summary>Where replies go.</summary>
		private readonly IProtocolOutput output;

		/// <summary>Where the <c>Disconnected</c> event after a <c>disconnect</c> goes.</summary>
		private readonly IBleEventSink events;

		/// <summary>stderr in production: free text, never parsed by the app.</summary>
		private readonly TextWriter log;

		/// <summary>How long a connect may take before it fails with <c>"timeout"</c>.</summary>
		private readonly TimeSpan connectTimeout;

		/// <summary>Completed once the <c>quit</c> reply has been written.</summary>
		private readonly TaskCompletionSource quitCompletion = new(TaskCreationOptions.RunContinuationsAsynchronously);

		/// <summary>Running connects with their address, so <c>disconnect</c> can end them. Also its own lock.</summary>
		private readonly HashSet<PendingConnect> connecting = [];

		/// <summary>One running connect.</summary>
		/// <param name="Address">The device address.</param>
		/// <param name="Abort">Cancelled by a <c>disconnect</c> of the same address.</param>
		private sealed record PendingConnect(ulong Address, CancellationTokenSource Abort);

		/// <summary>Creates a dispatcher.</summary>
		/// <param name="backend">The radio side.</param>
		/// <param name="output">Where replies go.</param>
		/// <param name="events">Where dispatcher-made events go.</param>
		/// <param name="log">Free text log (stderr).</param>
		/// <param name="connectTimeout">Connect timeout; <see langword="null"/> means <see cref="DefaultConnectTimeout"/>.</param>
		public RequestDispatcher(IBleBackend backend, IProtocolOutput output, IBleEventSink events, TextWriter log, TimeSpan? connectTimeout = null)
		{
			this.backend = backend;
			this.output = output;
			this.events = events;
			this.log = log;
			this.connectTimeout = connectTimeout ?? DefaultConnectTimeout;
		}

		/// <summary>Completes after the reply to a <c>quit</c> request was written.</summary>
		public Task QuitRequested => quitCompletion.Task;

		/// <summary>
		/// Parses and executes one line. A line that cannot be parsed gets an <c>ok:false</c> reply when its id
		/// could be recovered, otherwise it is logged and ignored. Never throws.
		/// </summary>
		/// <param name="line">One line from stdin.</param>
		/// <returns>A task that completes when the reply has been written.</returns>
		public Task HandleLineAsync(string line)
		{
			if (string.IsNullOrWhiteSpace(line))
				return Task.CompletedTask;

			var parsed = RequestParser.Parse(line);
			if (parsed.Request is not null)
				return ExecuteAsync(parsed.Request, parsed.Request.Id!.Value);

			if (parsed.Id is long id)
				output.WriteReply(Reply.Failure(id, parsed.Error ?? "malformed request"));
			else
				Log("ignored line (" + parsed.Error + "): " + line);
			return Task.CompletedTask;
		}

		/// <summary>Runs one parsed request and writes its reply, turning every exception into an error reply.</summary>
		/// <param name="request">The request.</param>
		/// <param name="id">Its id.</param>
		/// <returns>A task that completes when the reply has been written.</returns>
		private async Task ExecuteAsync(Request request, long id)
		{
			Reply reply;
			try
			{
				reply = await RunAsync(request, id);
			}
			catch (BleException exception)
			{
				reply = Reply.Failure(id, exception.Message);
			}
			catch (Exception exception)
			{
				Log("request " + id + " (" + request.Op + ") failed: " + exception);
				reply = Reply.Failure(id, exception.Message);
			}

			output.WriteReply(reply);

			if (!reply.Ok)
				return;
			if (request.Op == "disconnect")
				events.OnConnectionChanged(ParseAddress(request), false);
			else if (request.Op == "quit")
				quitCompletion.TrySetResult();
		}

		/// <summary>Validates the fields an operation needs and calls the backend.</summary>
		/// <param name="request">The request.</param>
		/// <param name="id">Its id.</param>
		/// <returns>The success reply.</returns>
		private async Task<Reply> RunAsync(Request request, long id)
		{
			switch (request.Op)
			{
				case null:
					throw new BleException("missing field: op");
				case "hello":
					return new Reply { Id = id, Ok = true, Version = HelperVersion, Protocol = ProtocolVersion };
				case "adapter":
					return new Reply { Id = id, Ok = true, On = await backend.IsAdapterOnAsync() };
				case "scanStart":
					backend.StartScan();
					return Reply.Success(id);
				case "scanStop":
					backend.StopScan();
					return Reply.Success(id);
				case "connect":
					return await ConnectAsync(ParseAddress(request), id);
				case "disconnect":
					{
						var address = ParseAddress(request);
						AbortConnects(address);
						await backend.DisconnectAsync(address);
						return Reply.Success(id);
					}
				case "read":
					{
						var address = ParseAddress(request);
						var value = await backend.ReadAsync(address, ParseUuid(request));
						return new Reply { Id = id, Ok = true, Value = Convert.ToBase64String(value) };
					}
				case "write":
					{
						var address = ParseAddress(request);
						var uuid = ParseUuid(request);
						var value = ParseValue(request);
						var withResponse = request.WithResponse ?? throw new BleException("missing field: withResponse");
						await backend.WriteAsync(address, uuid, value, withResponse);
						return Reply.Success(id);
					}
				case "notify":
					await backend.SubscribeAsync(ParseAddress(request), ParseUuid(request));
					return Reply.Success(id);
				case "quit":
					await backend.ShutdownAsync();
					return Reply.Success(id);
				default:
					throw new BleException("unknown op: " + request.Op);
			}
		}

		/// <summary>
		/// Connects with the protocol timeout. The backend gets a cancellation token; should it ignore the token,
		/// the dispatcher stops waiting a little later and still answers <c>"timeout"</c>. A <c>disconnect</c> of the
		/// same device ends it at once with <c>"cancelled"</c>.
		/// </summary>
		/// <param name="address">The device address.</param>
		/// <param name="id">The request id.</param>
		/// <returns>The reply with every characteristic UUID.</returns>
		private async Task<Reply> ConnectAsync(ulong address, long id)
		{
			using var timeout = new CancellationTokenSource(connectTimeout);
			using var abort = new CancellationTokenSource();
			using var giveUp = CancellationTokenSource.CreateLinkedTokenSource(timeout.Token, abort.Token);
			var pending = new PendingConnect(address, abort);
			lock (connecting)
				connecting.Add(pending);
			IReadOnlyList<Guid> characteristics;
			try
			{
				characteristics = await backend.ConnectAsync(address, giveUp.Token).WaitAsync(connectTimeout + CancellationGrace);
			}
			catch (OperationCanceledException) when (abort.IsCancellationRequested)
			{
				throw new BleException("cancelled");
			}
			catch (OperationCanceledException) when (timeout.IsCancellationRequested)
			{
				throw new BleException("timeout");
			}
			catch (TimeoutException)
			{
				throw new BleException("timeout");
			}
			finally
			{
				lock (connecting)
					connecting.Remove(pending);
			}
			return new Reply { Id = id, Ok = true, Characteristics = characteristics.Select(BleUuid.Format).ToArray() };
		}

		/// <summary>
		/// Ends the running connects of a device. Otherwise <c>disconnect</c> would have to wait for them, and the
		/// device would first be connected for a moment, up to 15 s after the user gave up (inbox/vapo-app#114).
		/// </summary>
		/// <param name="address">The device address.</param>
		private void AbortConnects(ulong address)
		{
			PendingConnect[] running;
			lock (connecting)
				running = [.. connecting.Where(connect => connect.Address == address)];
			foreach (var connect in running)
			{
				try
				{
					connect.Abort.Cancel();
				}
				catch (ObjectDisposedException)
				{
					// Finished in this very moment
				}
			}
		}

		/// <summary>Reads the required <c>address</c> field.</summary>
		/// <param name="request">The request.</param>
		/// <returns>The parsed address.</returns>
		private static ulong ParseAddress(Request request)
		{
			if (request.Address is null)
				throw new BleException("missing field: address");
			if (!BleAddress.TryParse(request.Address, out var address))
				throw new BleException("invalid address: " + request.Address);
			return address;
		}

		/// <summary>Reads the required <c>uuid</c> field.</summary>
		/// <param name="request">The request.</param>
		/// <returns>The parsed UUID.</returns>
		private static Guid ParseUuid(Request request)
		{
			if (request.Uuid is null)
				throw new BleException("missing field: uuid");
			if (!BleUuid.TryParse(request.Uuid, out var uuid))
				throw new BleException("invalid uuid: " + request.Uuid);
			return uuid;
		}

		/// <summary>Reads the required Base64 <c>value</c> field.</summary>
		/// <param name="request">The request.</param>
		/// <returns>The decoded bytes.</returns>
		private static byte[] ParseValue(Request request)
		{
			if (request.Value is null)
				throw new BleException("missing field: value");
			try
			{
				return Convert.FromBase64String(request.Value);
			}
			catch (FormatException)
			{
				throw new BleException("invalid value: not Base64");
			}
		}

		/// <summary>Writes one line to the free text log.</summary>
		/// <param name="message">The text.</param>
		private void Log(string message)
		{
			lock (log)
			{
				log.WriteLine(message);
				log.Flush();
			}
		}
	}
}
