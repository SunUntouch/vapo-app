using VapoBleHelper.Protocol;

namespace VapoBleHelper.Tests
{
	/// <summary>Parsing request lines.</summary>
	public class RequestParserTests
	{
		/// <summary>All fields of a write request arrive.</summary>
		[Fact]
		public void ParsesWrite()
		{
			var result = RequestParser.Parse("{\"id\":5,\"op\":\"write\",\"address\":\"C1:23:45:67:89:AB\",\"uuid\":\"00000001-5354-4f52-5a26-4249434b454c\",\"value\":\"AQI=\",\"withResponse\":false}");
			Assert.Null(result.Error);
			var request = Assert.IsType<Request>(result.Request);
			Assert.Equal(5, request.Id);
			Assert.Equal("write", request.Op);
			Assert.Equal("C1:23:45:67:89:AB", request.Address);
			Assert.Equal("00000001-5354-4f52-5a26-4249434b454c", request.Uuid);
			Assert.Equal("AQI=", request.Value);
			Assert.False(request.WithResponse);
		}

		/// <summary>Unknown fields are ignored (forward compatibility).</summary>
		[Fact]
		public void IgnoresUnknownFields()
		{
			var result = RequestParser.Parse("{\"id\":1,\"op\":\"hello\",\"client\":\"vapo\"}");
			Assert.NotNull(result.Request);
		}

		/// <summary>Lines without a usable id give no id, so no reply can be sent.</summary>
		[Theory]
		[InlineData("not json")]
		[InlineData("{\"id\":1,")]
		[InlineData("[1,2]")]
		[InlineData("42")]
		[InlineData("{\"op\":\"hello\"}")]
		[InlineData("{\"id\":\"1\",\"op\":\"hello\"}")]
		[InlineData("{\"id\":1.5,\"op\":\"hello\"}")]
		public void MalformedWithoutId(string line)
		{
			var result = RequestParser.Parse(line);
			Assert.Null(result.Request);
			Assert.Null(result.Id);
			Assert.NotNull(result.Error);
		}

		/// <summary>Valid JSON with a wrongly typed field still yields the id for an error reply.</summary>
		[Theory]
		[InlineData("{\"id\":9,\"op\":\"write\",\"withResponse\":\"yes\"}")]
		[InlineData("{\"id\":9,\"op\":42}")]
		[InlineData("{\"id\":9,\"op\":\"read\",\"address\":[1]}")]
		public void MalformedWithId(string line)
		{
			var result = RequestParser.Parse(line);
			Assert.Null(result.Request);
			Assert.Equal(9, result.Id);
			Assert.StartsWith("malformed request", result.Error);
		}
	}
}
