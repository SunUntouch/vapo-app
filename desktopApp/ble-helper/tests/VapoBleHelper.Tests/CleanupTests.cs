using VapoBleHelper.Cleanup;

namespace VapoBleHelper.Tests
{
	/// <summary>Nothing that holds a Bluetooth link open may be left behind (inbox/vapo-app#114).</summary>
	public class CleanupTests
	{
		/// <summary>Step limit short enough for a test.</summary>
		private static readonly TimeSpan ShortLimit = TimeSpan.FromMilliseconds(100);

		/// <summary>The free text log.</summary>
		private readonly StringWriter log = new();

		/// <summary>A step that throws is logged, and everything after it is still released.</summary>
		[Fact]
		public async Task AFailingStepDoesNotKeepTheOthers()
		{
			var released = new List<string>();
			var clean = await LinkRelease.RunAsync(
				[
					("handler", () => throw new InvalidOperationException("object closed")),
					("service", () => released.Add("service")),
					("session", () => released.Add("session")),
				],
				log);
			Assert.False(clean);
			Assert.Equal(["service", "session"], released);
			Assert.Contains("handler failed: object closed", log.ToString());
		}

		/// <summary>A step that never returns is left behind after the limit.</summary>
		[Fact]
		public async Task AHangingStepDoesNotKeepTheOthers()
		{
			using var never = new ManualResetEventSlim();
			var released = false;
			var clean = await LinkRelease.RunAsync([("service", () => never.Wait()), ("session", () => released = true)], log, ShortLimit)
				.WaitAsync(TimeSpan.FromSeconds(5));
			never.Set();
			Assert.False(clean);
			Assert.True(released);
			Assert.Contains("service hangs", log.ToString());
		}

		/// <summary>Without problems it says so and logs nothing.</summary>
		[Fact]
		public async Task ACleanReleaseLogsNothing()
		{
			Assert.True(await LinkRelease.RunAsync([("device", () => { })], log));
			Assert.Equal("", log.ToString());
		}

		/// <summary>What an operation opens after it was given up is closed.</summary>
		[Fact]
		public async Task ALateResultIsReleased()
		{
			var operation = new TaskCompletionSource<string>();
			var released = new TaskCompletionSource<string>();
			using var cancellation = new CancellationTokenSource();
			var waiting = LateResult.WaitOrReleaseAsync(operation.Task, released.SetResult, cancellation.Token);

			cancellation.Cancel();
			await Assert.ThrowsAnyAsync<OperationCanceledException>(() => waiting);
			Assert.False(released.Task.IsCompleted);
			operation.SetResult("services");
			Assert.Equal("services", await released.Task.WaitAsync(TimeSpan.FromSeconds(5)));
		}

		/// <summary>A result in time belongs to the caller.</summary>
		[Fact]
		public async Task AResultInTimeIsNotReleased()
		{
			var released = false;
			Assert.Equal("services", await LateResult.WaitOrReleaseAsync(Task.FromResult("services"), _ => released = true, CancellationToken.None));
			Assert.False(released);
		}
	}
}
