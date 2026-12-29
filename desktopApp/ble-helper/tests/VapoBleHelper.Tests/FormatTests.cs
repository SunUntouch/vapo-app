using VapoBleHelper.Protocol;

namespace VapoBleHelper.Tests
{
	/// <summary>Address and UUID text forms.</summary>
	public class FormatTests
	{
		/// <summary>Addresses are upper case hex with colons, most significant byte first.</summary>
		[Theory]
		[InlineData(0xC123456789ABUL, "C1:23:45:67:89:AB")]
		[InlineData(0UL, "00:00:00:00:00:00")]
		[InlineData(0xFFFFFFFFFFFFUL, "FF:FF:FF:FF:FF:FF")]
		[InlineData(0x0A0B0C0D0E0FUL, "0A:0B:0C:0D:0E:0F")]
		public void FormatsAddress(ulong address, string expected) => Assert.Equal(expected, BleAddress.Format(address));

		/// <summary>Parsing accepts both cases and round-trips.</summary>
		[Theory]
		[InlineData("C1:23:45:67:89:AB", 0xC123456789ABUL)]
		[InlineData("c1:23:45:67:89:ab", 0xC123456789ABUL)]
		[InlineData("00:00:00:00:00:01", 1UL)]
		public void ParsesAddress(string text, ulong expected)
		{
			Assert.True(BleAddress.TryParse(text, out var address));
			Assert.Equal(expected, address);
			Assert.Equal(text.ToUpperInvariant(), BleAddress.Format(address));
		}

		/// <summary>Anything but the exact colon form is rejected.</summary>
		[Theory]
		[InlineData(null)]
		[InlineData("")]
		[InlineData("C1-23-45-67-89-AB")]
		[InlineData("C1:23:45:67:89")]
		[InlineData("C1:23:45:67:89:AB:CD")]
		[InlineData("G1:23:45:67:89:AB")]
		[InlineData("+1:23:45:67:89:AB")]
		[InlineData(" 1:23:45:67:89:AB")]
		[InlineData("C123456789AB     ")]
		public void RejectsInvalidAddress(string? text) => Assert.False(BleAddress.TryParse(text, out _));

		/// <summary>UUIDs are lower case with dashes.</summary>
		[Fact]
		public void FormatsUuidLowerCaseWithDashes()
		{
			var uuid = Guid.Parse("10110001-5354-4F52-5A26-4249434B454C");
			Assert.Equal("10110001-5354-4f52-5a26-4249434b454c", BleUuid.Format(uuid));
		}

		/// <summary>Parsing accepts upper case but only the dashed layout.</summary>
		[Theory]
		[InlineData("10110001-5354-4f52-5a26-4249434b454c", true)]
		[InlineData("10110001-5354-4F52-5A26-4249434B454C", true)]
		[InlineData("{10110001-5354-4f52-5a26-4249434b454c}", false)]
		[InlineData("1011000153544f525a264249434b454c", false)]
		[InlineData("2a19", false)]
		[InlineData(null, false)]
		public void ParsesUuid(string? text, bool valid)
		{
			Assert.Equal(valid, BleUuid.TryParse(text, out var uuid));
			if (valid)
				Assert.Equal(text!.ToLowerInvariant(), BleUuid.Format(uuid));
		}
	}
}
