using System.Text.Json;

namespace VapoBleHelper.Protocol
{
	/// <summary>The outcome of parsing one request line.</summary>
	/// <param name="Request">The parsed request, <see langword="null"/> when the line was malformed.</param>
	/// <param name="Id">The request id if one could be found, also for a malformed line.</param>
	/// <param name="Error">Why the line was rejected, <see langword="null"/> on success.</param>
	internal readonly record struct ParseResult(Request? Request, long? Id, string? Error);

	/// <summary>Parses request lines with the source-generated <see cref="ProtocolJsonContext"/>.</summary>
	internal static class RequestParser
	{
		/// <summary>
		/// Parses one line. When the JSON is valid but a field has the wrong type, the id is still
		/// recovered so the app gets an <c>ok:false</c> reply instead of silence.
		/// </summary>
		/// <param name="line">One line from stdin without the line break.</param>
		/// <returns>The request or the error, plus the id if known.</returns>
		public static ParseResult Parse(string line)
		{
			JsonDocument document;
			try
			{
				document = JsonDocument.Parse(line);
			}
			catch (JsonException exception)
			{
				return new ParseResult(null, null, "malformed JSON: " + exception.Message);
			}

			using (document)
			{
				var root = document.RootElement;
				if (root.ValueKind != JsonValueKind.Object)
					return new ParseResult(null, null, "request is not a JSON object");

				long? id = null;
				if (root.TryGetProperty("id", out var idElement) && idElement.ValueKind == JsonValueKind.Number && idElement.TryGetInt64(out var idValue))
					id = idValue;

				Request? request;
				try
				{
					request = root.Deserialize(ProtocolJsonContext.Default.Request);
				}
				catch (JsonException exception)
				{
					return new ParseResult(null, id, "malformed request: " + exception.Message);
				}

				if (request is null)
					return new ParseResult(null, id, "malformed request");
				if (request.Id is null)
					return new ParseResult(null, null, "request without id");
				return new ParseResult(request, request.Id, null);
			}
		}
	}
}
