using System.Text.Json;
using VapoBleHelper.Dispatch;
using VapoBleHelper.Protocol;

namespace VapoBleHelper.Tests
{
	/// <summary>The dispatcher against a fake backend, checked on the produced JSON lines.</summary>
	public class RequestDispatcherTests
	{
		/// <summary>A characteristic UUID of the S&amp;B service.</summary>
		private const string Uuid = "00000001-5354-4f52-5a26-4249434b454c";

		/// <summary>A device address.</summary>
		private const string Address = "C1:23:45:67:89:AB";

		/// <summary>The fake radio.</summary>
		private readonly FakeBackend backend = new();

		/// <summary>stdout.</summary>
		private readonly StringWriter output = new();

		/// <summary>stderr.</summary>
		private readonly StringWriter log = new();

		/// <summary>The dispatcher under test.</summary>
		private readonly RequestDispatcher dispatcher;

		/// <summary>Wires the dispatcher with a short connect timeout.</summary>
		public RequestDispatcherTests()
		{
			var writer = new ProtocolWriter(output);
			dispatcher = new RequestDispatcher(backend, writer, new ProtocolEventSink(writer), log, TimeSpan.FromMilliseconds(200));
		}

		/// <summary>hello answers with version and protocol.</summary>
		[Fact]
		public async Task Hello()
		{
			await dispatcher.HandleLineAsync("{\"id\":1,\"op\":\"hello\"}");
			Assert.Equal(["{\"id\":1,\"ok\":true,\"version\":\"1.0.0\",\"protocol\":1}"], Lines());
		}

		/// <summary>adapter reports the backend's radio state.</summary>
		[Fact]
		public async Task Adapter()
		{
			backend.AdapterOn = false;
			await dispatcher.HandleLineAsync("{\"id\":2,\"op\":\"adapter\"}");
			Assert.Equal(["{\"id\":2,\"ok\":true,\"on\":false}"], Lines());
		}

		/// <summary>Scan start and stop reach the backend and reply ok.</summary>
		[Fact]
		public async Task ScanStartStop()
		{
			await dispatcher.HandleLineAsync("{\"id\":1,\"op\":\"scanStart\"}");
			await dispatcher.HandleLineAsync("{\"id\":2,\"op\":\"scanStop\"}");
			Assert.Equal(["scanStart", "scanStop"], backend.Calls);
			Assert.Equal(["{\"id\":1,\"ok\":true}", "{\"id\":2,\"ok\":true}"], Lines());
		}

		/// <summary>connect returns every characteristic in protocol form.</summary>
		[Fact]
		public async Task ConnectReturnsCharacteristics()
		{
			backend.Characteristics = [Guid.Parse(Uuid), Guid.Parse("00002A19-0000-1000-8000-00805F9B34FB")];
			await dispatcher.HandleLineAsync($"{{\"id\":3,\"op\":\"connect\",\"address\":\"{Address}\"}}");
			Assert.Equal(["connect C123456789AB"], backend.Calls);
			Assert.Equal([$"{{\"id\":3,\"ok\":true,\"characteristics\":[\"{Uuid}\",\"00002a19-0000-1000-8000-00805f9b34fb\"]}}"], Lines());
		}

		/// <summary>A connect that does not finish in time fails with "timeout".</summary>
		[Fact]
		public async Task ConnectTimesOut()
		{
			backend.ConnectGate = new TaskCompletionSource();
			await dispatcher.HandleLineAsync($"{{\"id\":4,\"op\":\"connect\",\"address\":\"{Address}\"}}");
			Assert.Equal(["{\"id\":4,\"ok\":false,\"error\":\"timeout\"}"], Lines());
		}

		/// <summary>disconnect replies first, then reports the link as Disconnected.</summary>
		[Fact]
		public async Task DisconnectRepliesThenSendsEvent()
		{
			await dispatcher.HandleLineAsync($"{{\"id\":5,\"op\":\"disconnect\",\"address\":\"{Address}\"}}");
			Assert.Equal(["disconnect C123456789AB"], backend.Calls);
			Assert.Equal(
				["{\"id\":5,\"ok\":true}", $"{{\"event\":\"connection\",\"address\":\"{Address}\",\"state\":\"Disconnected\"}}"],
				Lines());
		}

		/// <summary>
		/// disconnect ends a connect that is still running instead of waiting for it: the device must not be connected
		/// first, after the user gave up (inbox/vapo-app#114).
		/// </summary>
		[Fact]
		public async Task DisconnectAbortsARunningConnect()
		{
			var writer = new ProtocolWriter(output);
			var patient = new RequestDispatcher(backend, writer, new ProtocolEventSink(writer), log, TimeSpan.FromSeconds(30));
			backend.ConnectGate = new TaskCompletionSource();
			var connecting = patient.HandleLineAsync($"{{\"id\":3,\"op\":\"connect\",\"address\":\"{Address}\"}}");
			var other = patient.HandleLineAsync("{\"id\":4,\"op\":\"connect\",\"address\":\"D1:23:45:67:89:AB\"}");

			await patient.HandleLineAsync($"{{\"id\":5,\"op\":\"disconnect\",\"address\":\"{Address}\"}}");
			await connecting.WaitAsync(TimeSpan.FromSeconds(5));
			Assert.Contains("{\"id\":3,\"ok\":false,\"error\":\"cancelled\"}", Lines());
			Assert.Contains("{\"id\":5,\"ok\":true}", Lines());

			Assert.False(other.IsCompleted, "the connect of another device goes on");
			backend.ConnectGate.SetResult();
			await other.WaitAsync(TimeSpan.FromSeconds(5));
		}

		/// <summary>read returns the value as Base64.</summary>
		[Fact]
		public async Task ReadReturnsBase64()
		{
			backend.ReadValue = [1, 2, 3, 4];
			await dispatcher.HandleLineAsync($"{{\"id\":6,\"op\":\"read\",\"address\":\"{Address}\",\"uuid\":\"{Uuid}\"}}");
			Assert.Equal([$"read C123456789AB {Uuid}"], backend.Calls);
			Assert.Equal(["{\"id\":6,\"ok\":true,\"value\":\"AQIDBA==\"}"], Lines());
		}

		/// <summary>write decodes Base64 and passes the response flag; an empty value is allowed.</summary>
		[Theory]
		[InlineData("AQI=", true, "0102 True")]
		[InlineData("", false, " False")]
		public async Task WriteDecodesValue(string value, bool withResponse, string expectedTail)
		{
			var flag = withResponse ? "true" : "false";
			await dispatcher.HandleLineAsync($"{{\"id\":7,\"op\":\"write\",\"address\":\"{Address}\",\"uuid\":\"{Uuid}\",\"value\":\"{value}\",\"withResponse\":{flag}}}");
			Assert.Equal([$"write C123456789AB {Uuid} {expectedTail}"], backend.Calls);
			Assert.Equal(["{\"id\":7,\"ok\":true}"], Lines());
		}

		/// <summary>notify reaches the backend.</summary>
		[Fact]
		public async Task Notify()
		{
			await dispatcher.HandleLineAsync($"{{\"id\":8,\"op\":\"notify\",\"address\":\"{Address}\",\"uuid\":\"{Uuid}\"}}");
			Assert.Equal([$"notify C123456789AB {Uuid}"], backend.Calls);
			Assert.Equal(["{\"id\":8,\"ok\":true}"], Lines());
		}

		/// <summary>quit shuts the backend down, replies, then signals the exit.</summary>
		[Fact]
		public async Task QuitShutsDownThenReplies()
		{
			Assert.False(dispatcher.QuitRequested.IsCompleted);
			await dispatcher.HandleLineAsync("{\"id\":9,\"op\":\"quit\"}");
			Assert.Equal(["shutdown"], backend.Calls);
			Assert.Equal(["{\"id\":9,\"ok\":true}"], Lines());
			Assert.True(dispatcher.QuitRequested.IsCompleted);
		}

		/// <summary>Missing and invalid fields give a short error and never reach the backend.</summary>
		[Theory]
		[InlineData("{\"id\":1}", "missing field: op")]
		[InlineData("{\"id\":1,\"op\":\"teleport\"}", "unknown op: teleport")]
		[InlineData("{\"id\":1,\"op\":\"connect\"}", "missing field: address")]
		[InlineData("{\"id\":1,\"op\":\"connect\",\"address\":\"C1-23-45-67-89-AB\"}", "invalid address: C1-23-45-67-89-AB")]
		[InlineData("{\"id\":1,\"op\":\"read\",\"address\":\"" + Address + "\"}", "missing field: uuid")]
		[InlineData("{\"id\":1,\"op\":\"notify\",\"address\":\"" + Address + "\",\"uuid\":\"2a19\"}", "invalid uuid: 2a19")]
		[InlineData("{\"id\":1,\"op\":\"write\",\"address\":\"" + Address + "\",\"uuid\":\"" + Uuid + "\",\"withResponse\":true}", "missing field: value")]
		[InlineData("{\"id\":1,\"op\":\"write\",\"address\":\"" + Address + "\",\"uuid\":\"" + Uuid + "\",\"value\":\"%%%\",\"withResponse\":true}", "invalid value: not Base64")]
		[InlineData("{\"id\":1,\"op\":\"write\",\"address\":\"" + Address + "\",\"uuid\":\"" + Uuid + "\",\"value\":\"AQI=\"}", "missing field: withResponse")]
		[InlineData("{\"id\":1,\"op\":\"disconnect\"}", "missing field: address")]
		public async Task RejectsInvalidRequests(string line, string error)
		{
			await dispatcher.HandleLineAsync(line);
			Assert.Empty(backend.Calls);
			var reply = Assert.Single(Lines());
			Assert.Equal(error, ErrorOf(reply, 1));
		}

		/// <summary>A wrongly typed field is answered when the id can be recovered.</summary>
		[Fact]
		public async Task MalformedRequestWithIdGetsErrorReply()
		{
			await dispatcher.HandleLineAsync("{\"id\":12,\"op\":\"write\",\"withResponse\":\"yes\"}");
			var reply = Assert.Single(Lines());
			Assert.StartsWith("malformed request", ErrorOf(reply, 12));
		}

		/// <summary>Garbage without an id is only logged; blank lines are skipped silently.</summary>
		[Fact]
		public async Task GarbageWithoutIdIsLoggedOnly()
		{
			await dispatcher.HandleLineAsync("this is not json");
			await dispatcher.HandleLineAsync("{\"op\":\"hello\"}");
			await dispatcher.HandleLineAsync("   ");
			Assert.Empty(Lines());
			Assert.Equal(2, log.ToString().Split('\n', StringSplitOptions.RemoveEmptyEntries).Length);
		}

		/// <summary>An expected backend failure becomes the error text.</summary>
		[Fact]
		public async Task BackendFailureBecomesErrorReply()
		{
			backend.Failure = new BleException("not connected");
			await dispatcher.HandleLineAsync($"{{\"id\":13,\"op\":\"read\",\"address\":\"{Address}\",\"uuid\":\"{Uuid}\"}}");
			Assert.Equal(["{\"id\":13,\"ok\":false,\"error\":\"not connected\"}"], Lines());
		}

		/// <summary>An unexpected exception is also answered (and logged), never swallowed.</summary>
		[Fact]
		public async Task UnexpectedFailureBecomesErrorReply()
		{
			backend.Failure = new InvalidOperationException("boom");
			await dispatcher.HandleLineAsync($"{{\"id\":14,\"op\":\"notify\",\"address\":\"{Address}\",\"uuid\":\"{Uuid}\"}}");
			Assert.Equal(["{\"id\":14,\"ok\":false,\"error\":\"boom\"}"], Lines());
			Assert.Contains("boom", log.ToString());
		}

		/// <summary>A pending connect does not block later requests; each reply carries its own id.</summary>
		[Fact]
		public async Task OverlappingRequestsAreAnsweredIndependently()
		{
			var writer = new ProtocolWriter(output);
			var slowDispatcher = new RequestDispatcher(backend, writer, new ProtocolEventSink(writer), log, TimeSpan.FromSeconds(30));
			backend.ConnectGate = new TaskCompletionSource();
			backend.Characteristics = [Guid.Parse(Uuid)];

			var connect = slowDispatcher.HandleLineAsync($"{{\"id\":20,\"op\":\"connect\",\"address\":\"{Address}\"}}");
			await slowDispatcher.HandleLineAsync("{\"id\":21,\"op\":\"hello\"}");
			await slowDispatcher.HandleLineAsync("{\"id\":22,\"op\":\"scanStop\"}");
			Assert.False(connect.IsCompleted);

			backend.ConnectGate.SetResult();
			await connect;

			var ids = Lines().Select(line => JsonDocument.Parse(line).RootElement.GetProperty("id").GetInt64()).ToArray();
			Assert.Equal([21, 22, 20], ids);
		}

		/// <summary>Splits the written output into lines.</summary>
		/// <returns>Every line without its line break.</returns>
		private string[] Lines() => output.ToString().Split('\n', StringSplitOptions.RemoveEmptyEntries);

		/// <summary>Checks a line is a failure reply with the given id and returns its error.</summary>
		/// <param name="line">The reply line.</param>
		/// <param name="id">The expected id.</param>
		/// <returns>The error text.</returns>
		private static string ErrorOf(string line, long id)
		{
			using var document = JsonDocument.Parse(line);
			var root = document.RootElement;
			Assert.Equal(id, root.GetProperty("id").GetInt64());
			Assert.False(root.GetProperty("ok").GetBoolean());
			return root.GetProperty("error").GetString()!;
		}
	}
}
