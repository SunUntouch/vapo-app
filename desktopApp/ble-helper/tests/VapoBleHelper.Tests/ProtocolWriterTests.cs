using System.Text.Json;
using VapoBleHelper.Dispatch;
using VapoBleHelper.Protocol;

namespace VapoBleHelper.Tests
{
	/// <summary>Exact JSON lines of replies and events.</summary>
	public class ProtocolWriterTests
	{
		/// <summary>Collects the written text.</summary>
		private readonly StringWriter text = new();

		/// <summary>The writer under test.</summary>
		private readonly ProtocolWriter writer;

		/// <summary>Creates the writer over <see cref="text"/>.</summary>
		public ProtocolWriterTests() => writer = new ProtocolWriter(text);

		/// <summary>A plain success reply has only id and ok.</summary>
		[Fact]
		public void WritesPlainSuccess()
		{
			writer.WriteReply(Reply.Success(7));
			Assert.Equal("{\"id\":7,\"ok\":true}\n", text.ToString());
		}

		/// <summary>An error reply carries the text.</summary>
		[Fact]
		public void WritesFailure()
		{
			writer.WriteReply(Reply.Failure(3, "not connected"));
			Assert.Equal("{\"id\":3,\"ok\":false,\"error\":\"not connected\"}\n", text.ToString());
		}

		/// <summary>The hello reply from the protocol example.</summary>
		[Fact]
		public void WritesHelloReply()
		{
			writer.WriteReply(new Reply { Id = 1, Ok = true, Version = "1.0.0", Protocol = 1 });
			Assert.Equal("{\"id\":1,\"ok\":true,\"version\":\"1.0.0\",\"protocol\":1}\n", text.ToString());
		}

		/// <summary>Adapter, characteristics and value replies.</summary>
		[Fact]
		public void WritesDataReplies()
		{
			writer.WriteReply(new Reply { Id = 2, Ok = true, On = false });
			writer.WriteReply(new Reply { Id = 3, Ok = true, Characteristics = ["00000001-5354-4f52-5a26-4249434b454c"] });
			writer.WriteReply(new Reply { Id = 4, Ok = true, Value = "" });
			Assert.Equal(
				"{\"id\":2,\"ok\":true,\"on\":false}\n" +
				"{\"id\":3,\"ok\":true,\"characteristics\":[\"00000001-5354-4f52-5a26-4249434b454c\"]}\n" +
				"{\"id\":4,\"ok\":true,\"value\":\"\"}\n",
				text.ToString());
		}

		/// <summary>Every event type, including a JSON null name.</summary>
		[Fact]
		public void WritesEvents()
		{
			var sink = new ProtocolEventSink(writer);
			sink.OnAdvertisement(0xC123456789AB, null, -61);
			sink.OnAdvertisement(0xC123456789AB, "VENTY", -60);
			sink.OnNotification(0xC123456789AB, Guid.Parse("00000001-5354-4f52-5a26-4249434b454c"), [1, 2, 3, 4]);
			sink.OnConnectionChanged(0xC123456789AB, true);
			sink.OnConnectionChanged(0xC123456789AB, false);
			sink.OnAdapterChanged(true);
			Assert.Equal(
				"{\"event\":\"adv\",\"address\":\"C1:23:45:67:89:AB\",\"name\":null,\"rssi\":-61}\n" +
				"{\"event\":\"adv\",\"address\":\"C1:23:45:67:89:AB\",\"name\":\"VENTY\",\"rssi\":-60}\n" +
				"{\"event\":\"notification\",\"address\":\"C1:23:45:67:89:AB\",\"uuid\":\"00000001-5354-4f52-5a26-4249434b454c\",\"value\":\"AQIDBA==\"}\n" +
				"{\"event\":\"connection\",\"address\":\"C1:23:45:67:89:AB\",\"state\":\"Connected\"}\n" +
				"{\"event\":\"connection\",\"address\":\"C1:23:45:67:89:AB\",\"state\":\"Disconnected\"}\n" +
				"{\"event\":\"adapter\",\"on\":true}\n",
				text.ToString());
		}

		/// <summary>Special characters in names stay valid JSON and decode to the original text.</summary>
		[Fact]
		public void EscapesNames()
		{
			new ProtocolEventSink(writer).OnAdvertisement(1, "S&B \"VY\" \u00e4", -50);
			using var document = JsonDocument.Parse(text.ToString());
			Assert.Equal("S&B \"VY\" \u00e4", document.RootElement.GetProperty("name").GetString());
		}

		/// <summary>Lines written from many threads at once never interleave.</summary>
		[Fact]
		public async Task ConcurrentWritesStayWholeLines()
		{
			var sink = new ProtocolEventSink(writer);
			var tasks = Enumerable.Range(0, 8).Select(thread => Task.Run(() =>
			{
				for (var index = 0; index < 200; index++)
				{
					sink.OnNotification((ulong)thread, Guid.NewGuid(), new byte[64]);
					writer.WriteReply(Reply.Success((thread * 1000) + index));
				}
			}));
			await Task.WhenAll(tasks);

			var lines = text.ToString().Split('\n', StringSplitOptions.RemoveEmptyEntries);
			Assert.Equal(8 * 200 * 2, lines.Length);
			foreach (var line in lines)
			{
				using var document = JsonDocument.Parse(line);
				Assert.Equal(JsonValueKind.Object, document.RootElement.ValueKind);
			}
		}
	}
}
