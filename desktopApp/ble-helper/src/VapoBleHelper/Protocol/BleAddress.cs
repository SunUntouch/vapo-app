using System.Globalization;

namespace VapoBleHelper.Protocol
{
	/// <summary>
	/// Converts between the 48 bit Bluetooth address WinRT uses (<see cref="ulong"/>) and the
	/// protocol text form <c>"AA:BB:CC:DD:EE:FF"</c> (upper case hex, most significant byte first, as on Android).
	/// </summary>
	internal static class BleAddress
	{
		/// <summary>Formats a WinRT address as <c>"AA:BB:CC:DD:EE:FF"</c>.</summary>
		/// <param name="address">The address; only the lower 48 bits are used.</param>
		/// <returns>The upper case text form with colons.</returns>
		public static string Format(ulong address)
		{
			Span<char> text = stackalloc char[17];
			for (var byteIndex = 0; byteIndex < 6; byteIndex++)
			{
				var value = (byte)(address >> ((5 - byteIndex) * 8));
				value.TryFormat(text.Slice(byteIndex * 3, 2), out _, "X2", CultureInfo.InvariantCulture);
				if (byteIndex < 5)
					text[(byteIndex * 3) + 2] = ':';
			}
			return new string(text);
		}

		/// <summary>
		/// Parses <c>"AA:BB:CC:DD:EE:FF"</c> (hex digits in either case) into a WinRT address.
		/// </summary>
		/// <param name="text">The text form.</param>
		/// <param name="address">The parsed address, 0 when parsing failed.</param>
		/// <returns><see langword="true"/> when the text was a valid address.</returns>
		public static bool TryParse(string? text, out ulong address)
		{
			address = 0;
			if (text is null || text.Length != 17)
				return false;
			ulong result = 0;
			for (var byteIndex = 0; byteIndex < 6; byteIndex++)
			{
				var start = byteIndex * 3;
				if (byteIndex < 5 && text[start + 2] != ':')
					return false;
				if (!byte.TryParse(text.AsSpan(start, 2), NumberStyles.AllowHexSpecifier, CultureInfo.InvariantCulture, out var value))
					return false;
				result = (result << 8) | value;
			}
			address = result;
			return true;
		}
	}
}
