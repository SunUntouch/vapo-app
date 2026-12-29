namespace VapoBleHelper.Cleanup
{
	/// <summary>
	/// Releases what holds a Bluetooth link open. Windows only drops the link once every WinRT object of it is
	/// closed, and it gives no second chance: the helper forgets the connection, so an object that is skipped keeps
	/// the device connected until the helper ends (inbox/vapo-app#114). So one step that fails, or hangs (seen with
	/// <c>GattDeviceService.Close</c> by other projects), must not keep the others from running.
	/// </summary>
	internal static class LinkRelease
	{
		/// <summary>How long one step may take before the next one starts anyway.</summary>
		public static readonly TimeSpan DefaultStepLimit = TimeSpan.FromMilliseconds(500);

		/// <summary>Runs every step in order, each on the thread pool, so a hanging one never blocks the caller.</summary>
		/// <param name="steps">Name (for the log) and action of each step.</param>
		/// <param name="log">Free text log.</param>
		/// <param name="stepLimit">Longest wait per step; <see langword="null"/> means <see cref="DefaultStepLimit"/>.</param>
		/// <returns>Whether every step went through in time.</returns>
		public static async Task<bool> RunAsync(IEnumerable<(string Name, Action Run)> steps, TextWriter log, TimeSpan? stepLimit = null)
		{
			var clean = true;
			foreach (var (name, run) in steps)
			{
				try
				{
					await Task.Run(run).WaitAsync(stepLimit ?? DefaultStepLimit);
				}
				catch (TimeoutException)
				{
					clean = false;
					log.WriteLine($"release: {name} hangs, going on without it");
				}
				catch (Exception exception)
				{
					clean = false;
					log.WriteLine($"release: {name} failed: {exception.Message}");
				}
			}
			return clean;
		}
	}
}
