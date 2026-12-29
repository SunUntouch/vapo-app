using VapoBleHelper.Dispatch;
using Windows.Devices.Bluetooth.GenericAttributeProfile;

namespace VapoBleHelper.WinRt
{
	/// <summary>Turns WinRT GATT results into the protocol's short error texts.</summary>
	internal static class GattErrors
	{
		/// <summary>Throws a <see cref="BleException"/> unless the status is <see cref="GattCommunicationStatus.Success"/>.</summary>
		/// <param name="status">The communication status.</param>
		/// <param name="protocolError">The ATT error code when the status is <see cref="GattCommunicationStatus.ProtocolError"/>.</param>
		public static void ThrowIfFailed(GattCommunicationStatus status, byte? protocolError)
		{
			if (status == GattCommunicationStatus.Success)
				return;
			throw new BleException(Describe(status, protocolError));
		}

		/// <summary>Builds the error text, for example <c>"GATT status: Unreachable"</c>.</summary>
		/// <param name="status">The communication status.</param>
		/// <param name="protocolError">The ATT error code, appended for protocol errors.</param>
		/// <returns>The error text.</returns>
		public static string Describe(GattCommunicationStatus status, byte? protocolError) =>
			status == GattCommunicationStatus.ProtocolError && protocolError is byte code
				? $"GATT status: ProtocolError 0x{code:X2}"
				: "GATT status: " + status;
	}
}
