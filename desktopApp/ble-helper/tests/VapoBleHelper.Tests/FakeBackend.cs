using VapoBleHelper.Dispatch;

namespace VapoBleHelper.Tests
{
	/// <summary>Scriptable <see cref="IBleBackend"/> that records every call.</summary>
	internal sealed class FakeBackend : IBleBackend
	{
		/// <summary>Every call as text, in order, for example <c>"write C123456789AB 0102 False"</c>.</summary>
		public List<string> Calls { get; } = [];

		/// <summary>What <see cref="IsAdapterOnAsync"/> returns.</summary>
		public bool AdapterOn { get; set; } = true;

		/// <summary>What <see cref="ReadAsync"/> returns.</summary>
		public byte[] ReadValue { get; set; } = [];

		/// <summary>When set, <see cref="ConnectAsync"/> awaits this before returning <see cref="Characteristics"/>.</summary>
		public TaskCompletionSource? ConnectGate { get; set; }

		/// <summary>Whether <see cref="ConnectAsync"/> ignores its cancellation token while waiting for <see cref="ConnectGate"/>.</summary>
		public bool IgnoreCancellation { get; set; }

		/// <summary>What <see cref="ConnectAsync"/> returns.</summary>
		public IReadOnlyList<Guid> Characteristics { get; set; } = [];

		/// <summary>When set, every device call throws it.</summary>
		public Exception? Failure { get; set; }

		/// <inheritdoc/>
		public Task<bool> IsAdapterOnAsync() => Task.FromResult(AdapterOn);

		/// <inheritdoc/>
		public void StartScan() => Record("scanStart");

		/// <inheritdoc/>
		public void StopScan() => Record("scanStop");

		/// <inheritdoc/>
		public async Task<IReadOnlyList<Guid>> ConnectAsync(ulong address, CancellationToken cancellation)
		{
			Record($"connect {address:X12}");
			ThrowIfFailing();
			if (ConnectGate is not null)
				await (IgnoreCancellation ? ConnectGate.Task : ConnectGate.Task.WaitAsync(cancellation));
			return Characteristics;
		}

		/// <inheritdoc/>
		public Task DisconnectAsync(ulong address)
		{
			Record($"disconnect {address:X12}");
			return Task.CompletedTask;
		}

		/// <inheritdoc/>
		public Task<byte[]> ReadAsync(ulong address, Guid uuid)
		{
			Record($"read {address:X12} {uuid}");
			ThrowIfFailing();
			return Task.FromResult(ReadValue);
		}

		/// <inheritdoc/>
		public Task WriteAsync(ulong address, Guid uuid, byte[] value, bool withResponse)
		{
			Record($"write {address:X12} {uuid} {Convert.ToHexString(value)} {withResponse}");
			ThrowIfFailing();
			return Task.CompletedTask;
		}

		/// <inheritdoc/>
		public Task SubscribeAsync(ulong address, Guid uuid)
		{
			Record($"notify {address:X12} {uuid}");
			ThrowIfFailing();
			return Task.CompletedTask;
		}

		/// <inheritdoc/>
		public Task ShutdownAsync()
		{
			Record("shutdown");
			return Task.CompletedTask;
		}

		/// <summary>Records one call.</summary>
		/// <param name="call">The call as text.</param>
		private void Record(string call)
		{
			lock (Calls)
				Calls.Add(call);
		}

		/// <summary>Throws <see cref="Failure"/> if set.</summary>
		private void ThrowIfFailing()
		{
			if (Failure is not null)
				throw Failure;
		}
	}
}
