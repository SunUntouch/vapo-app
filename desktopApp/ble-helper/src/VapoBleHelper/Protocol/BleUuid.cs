namespace VapoBleHelper.Protocol
{
	/// <summary>
	/// Converts between <see cref="Guid"/> and the protocol UUID form: 128 bit, lower case, with dashes
	/// (<c>"10110001-5354-4f52-5a26-4249434b454c"</c>).
	/// </summary>
	internal static class BleUuid
	{
		/// <summary>Formats a UUID in the protocol form.</summary>
		/// <param name="uuid">The UUID.</param>
		/// <returns>Lower case text with dashes and without braces.</returns>
		public static string Format(Guid uuid) => uuid.ToString("D");

		/// <summary>Parses a UUID in the protocol form (upper case hex is accepted too).</summary>
		/// <param name="text">The text form; must have the dashed 36 character layout.</param>
		/// <param name="uuid">The parsed UUID, <see cref="Guid.Empty"/> when parsing failed.</param>
		/// <returns><see langword="true"/> when the text was a valid UUID.</returns>
		public static bool TryParse(string? text, out Guid uuid)
		{
			uuid = Guid.Empty;
			return text is not null && Guid.TryParseExact(text, "D", out uuid);
		}
	}
}
