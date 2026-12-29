namespace VapoBleHelper.Cleanup
{
	/// <summary>
	/// Waiting for a WinRT operation that opens something, with a way to give up. An operation that is given up can
	/// still succeed, and nobody would close what it opened: a service from a cancelled discovery holds the link of
	/// the device open until the helper ends (inbox/vapo-app#114).
	/// </summary>
	internal static class LateResult
	{
		/// <summary>Waits for <paramref name="operation"/>; after a cancellation its late result is released.</summary>
		/// <typeparam name="T">What the operation returns.</typeparam>
		/// <param name="operation">The running operation. Do not pass it the token as well, or the late result is lost.</param>
		/// <param name="release">Closes a result that came too late.</param>
		/// <param name="cancellation">Gives up waiting.</param>
		/// <returns>The result.</returns>
		public static async Task<T> WaitOrReleaseAsync<T>(Task<T> operation, Action<T> release, CancellationToken cancellation)
		{
			try
			{
				return await operation.WaitAsync(cancellation);
			}
			catch (OperationCanceledException)
			{
				_ = operation.ContinueWith(late => release(late.Result), CancellationToken.None, TaskContinuationOptions.OnlyOnRanToCompletion, TaskScheduler.Default);
				throw;
			}
		}
	}
}
