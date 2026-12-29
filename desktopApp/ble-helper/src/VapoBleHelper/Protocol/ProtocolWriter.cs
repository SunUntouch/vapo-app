using System.Text.Json;

namespace VapoBleHelper.Protocol
{
	/// <summary>Where replies and events go: one JSON object per line.</summary>
	internal interface IProtocolOutput
	{
		/// <summary>Writes a reply line.</summary>
		/// <param name="reply">The reply.</param>
		void WriteReply(Reply reply);

		/// <summary>Writes an <c>adv</c> event line.</summary>
		/// <param name="advertisement">The event.</param>
		void WriteEvent(AdvertisementEvent advertisement);

		/// <summary>Writes a <c>notification</c> event line.</summary>
		/// <param name="notification">The event.</param>
		void WriteEvent(NotificationEvent notification);

		/// <summary>Writes a <c>connection</c> event line.</summary>
		/// <param name="connection">The event.</param>
		void WriteEvent(ConnectionEvent connection);

		/// <summary>Writes an <c>adapter</c> event line.</summary>
		/// <param name="adapter">The event.</param>
		void WriteEvent(AdapterEvent adapter);
	}

	/// <summary>
	/// Serializes protocol messages to a <see cref="TextWriter"/> (stdout in production). Replies come from
	/// request tasks and events from WinRT threads, so every line is written and flushed under one lock:
	/// lines never interleave.
	/// </summary>
	/// <param name="writer">The target; written with <c>\n</c> line ends and flushed after every line.</param>
	internal sealed class ProtocolWriter(TextWriter writer) : IProtocolOutput
	{
		/// <summary>Serializes access to the <c>writer</c>.</summary>
		private readonly Lock writeLock = new();

		/// <inheritdoc/>
		public void WriteReply(Reply reply) => WriteLine(JsonSerializer.Serialize(reply, ProtocolJsonContext.Default.Reply));

		/// <inheritdoc/>
		public void WriteEvent(AdvertisementEvent advertisement) => WriteLine(JsonSerializer.Serialize(advertisement, ProtocolJsonContext.Default.AdvertisementEvent));

		/// <inheritdoc/>
		public void WriteEvent(NotificationEvent notification) => WriteLine(JsonSerializer.Serialize(notification, ProtocolJsonContext.Default.NotificationEvent));

		/// <inheritdoc/>
		public void WriteEvent(ConnectionEvent connection) => WriteLine(JsonSerializer.Serialize(connection, ProtocolJsonContext.Default.ConnectionEvent));

		/// <inheritdoc/>
		public void WriteEvent(AdapterEvent adapter) => WriteLine(JsonSerializer.Serialize(adapter, ProtocolJsonContext.Default.AdapterEvent));

		/// <summary>Writes one finished JSON line. A closed pipe is ignored: the app is gone, nothing to tell.</summary>
		/// <param name="json">The serialized message without line break.</param>
		private void WriteLine(string json)
		{
			lock (writeLock)
			{
				try
				{
					writer.Write(json);
					writer.Write('\n');
					writer.Flush();
				}
				catch (IOException)
				{
				}
				catch (ObjectDisposedException)
				{
				}
			}
		}
	}
}
