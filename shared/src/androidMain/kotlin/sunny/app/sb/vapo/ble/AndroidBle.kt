package sunny.app.sb.vapo.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import java.util.Collections
import java.util.UUID
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** Pause before the next connect attempt. */
private const val CONNECT_RETRY_DELAY_MS = 600L

/** How long a disconnect by the user may take before the link is dropped anyway. */
private const val DISCONNECT_TIMEOUT_MS = 3_000L

/**
 * The same for a link given up because an operation got no answer. Longer than the 5 s after which the
 * radio itself declares a silent device lost, so Android gets to report the end (see [AndroidBleConnection]).
 */
private const val GIVE_UP_TIMEOUT_MS = 6_000L

/**
 * Android BLE via the framework API. The app checks the permissions (BLUETOOTH_SCAN/CONNECT)
 * before use, hence @SuppressLint("MissingPermission") here.
 */
@SuppressLint("MissingPermission")
class AndroidBlePlatform(context: Context) : BlePlatform {
    private val appContext = context.applicationContext
    private val adapter: BluetoothAdapter? =
        appContext.getSystemService(BluetoothManager::class.java)?.adapter

    val isBluetoothEnabled: Boolean get() = adapter?.isEnabled == true

    private val _bluetoothOn = MutableStateFlow(isBluetoothEnabled)
    override val bluetoothOn: StateFlow<Boolean> = _bluetoothOn.asStateFlow()

    /** Open connections, so they can be released when Bluetooth goes off (weak: they end with the device). */
    private val connections: MutableSet<AndroidBleConnection> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    /** Device objects from scans since Bluetooth was last switched on, by address (see [resolve]). */
    private val seen = ConcurrentHashMap<String, BluetoothDevice>()

    /**
     * Follows the adapter state. Without it the app noticed a switched-off or switched-on Bluetooth
     * only when the screen came back (issue #10), and connections stayed "connecting" in between.
     */
    private val adapterReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                    _bluetoothOn.value = false
                    // The stack forgets what it saw; so do we
                    seen.clear()
                    // The stack does not always report the lost link: release every GATT client here
                    val open = synchronized(connections) { connections.toList() }
                    open.forEach { it.onAdapterOff() }
                }
                BluetoothAdapter.STATE_ON -> _bluetoothOn.value = true
            }
        }
    }

    init {
        val filter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        // A system broadcast still reaches a receiver that is not exported to other apps
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            appContext.registerReceiver(adapterReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else
            appContext.registerReceiver(adapterReceiver, filter)
    }

    /** Reads the adapter state again (on returning to the app, in case a broadcast was missed). */
    fun refreshBluetoothState() {
        _bluetoothOn.value = isBluetoothEnabled
    }

    override val scanner: BleScanner = object : BleScanner {
        override fun scan(): Flow<BleAdvertisement> = callbackFlow {
            val scanner = adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner
                ?: throw BleException("Bluetooth is turned off")
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    // Keep the device object of the scan: it knows the address type (see [resolve])
                    seen[result.device.address] = result.device
                    trySend(
                        BleAdvertisement(
                            address = result.device.address,
                            name = result.scanRecord?.deviceName ?: result.device.name,
                            rssi = result.rssi,
                        )
                    )
                }

                override fun onBatchScanResults(results: MutableList<ScanResult>) {
                    results.forEach { onScanResult(0, it) }
                }

                override fun onScanFailed(errorCode: Int) {
                    close(BleException("Scan failed (code $errorCode)"))
                }
            }
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
            scanner.startScan(null, settings, callback)
            awaitClose { runCatching { scanner.stopScan(callback) } }
        }
    }

    override fun connectionTo(address: String): BleConnection {
        if (adapter == null)
            throw BleException("No Bluetooth adapter")
        return AndroidBleConnection(appContext) { resolve(address) }.also { connections.add(it) }
    }

    /**
     * The device object for a connection attempt. The S&B devices use random static addresses and
     * are never paired. A device object made from the bare address ([BluetoothAdapter.getRemoteDevice])
     * counts as a public address until the stack has seen the device in a scan, and after Bluetooth
     * was switched off and on the stack has forgotten it (likely cause of issue #10). So the object
     * of the latest scan is preferred, and the controller scans first for a device that is not in
     * [seen] yet ([knows]).
     */
    private fun resolve(address: String): BluetoothDevice =
        seen[address] ?: adapter?.getRemoteDevice(address) ?: throw BleException("No Bluetooth adapter")

    /** True once a scan since Bluetooth was switched on has seen [address] (its object knows the address type). */
    override fun knows(address: String): Boolean = seen.containsKey(address)
}

/**
 * A GATT connection to one device.
 *
 * Important Android quirks handled here:
 * - **One operation at a time:** Android refuses a read/write while another one is still running, also
 *   when nobody waits for that one any more. Therefore all operations go through the
 *   [GattOperationQueue] of their link, which waits for each callback.
 * - **An operation without an answer blocks Android until the link ends**, so the link is given up
 *   ([hangUp]) and the controller connects again. The same goes for a refused start: the queue lets only
 *   one operation run, so "busy" means that Android waits for an answer that never comes.
 * - **Every connection attempt is a [Link] of its own** with its own callback, GATT client and queue. A
 *   late callback of an old link therefore cannot touch the current one.
 * - **Close only after the disconnect was reported** (or a time limit): the Bluetooth service keeps its
 *   "a write is running" mark per device address, not per client, and clears it when it reports the
 *   disconnect. Closed too early, the next connection may start with all writes refused.
 * - **Callbacks arrive on a binder thread** and are brought into the coroutine world via
 *   CompletableDeferred or SharedFlow.
 * - **API 33 changed the callback signatures** (value as parameter instead of `ch.value`).
 *   Both variants are implemented; depending on the Android version the system calls only one.
 * - **Status 133 / sporadic connection errors** are normal on Android, hence up to
 *   [CONNECT_ATTEMPTS] connection attempts.
 * - After a disconnect `BluetoothGatt.close()` must be called, otherwise the system runs out
 *   of GATT clients (max. about 30).
 * - **The device object is looked up per attempt** ([device]): a scan in between may have
 *   produced a better one (address type known), see [AndroidBlePlatform.connectionTo].
 */
@SuppressLint("MissingPermission")
internal class AndroidBleConnection(
    private val context: Context,
    private val device: () -> BluetoothDevice,
) : BleConnection {

    private val _state = MutableStateFlow(ConnectionState.Disconnected)
    override val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _notifications = MutableSharedFlow<BleNotification>(extraBufferCapacity = 128)
    override val notifications: SharedFlow<BleNotification> = _notifications.asSharedFlow()

    /** Waits for running operations and ends links, also when the caller is cancelled. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The current link; null exactly while [state] is "disconnected". Both change together under [lock]. */
    @Volatile private var link: Link? = null
    private val lock = Any()

    /** One connection attempt and the connection that comes out of it. */
    private inner class Link : BluetoothGattCallback() {
        @Volatile var gatt: BluetoothGatt? = null

        /** Completed once the services are known, failed if the link ends before. */
        val ready = CompletableDeferred<Unit>()

        /** Completed when the link is closed for good. */
        val ended = CompletableDeferred<Unit>()

        /** [hangUp] was called; guarded by [lock]. */
        var hangingUp = false

        val operations = GattOperationQueue(scope, OP_TIMEOUT_MS) { error -> hangUp(this, error, GIVE_UP_TIMEOUT_MS) }

        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            // The callback can be faster than the return of connectGatt
            if (!ended.isCompleted) gatt = g
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                if (!g.discoverServices())
                    ready.completeExceptionally(BleException("Service discovery could not be started"))
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                end(this, BleException("Disconnected (status $status)"))
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                ready.completeExceptionally(BleException("Service discovery failed ($status)"))
                return
            }
            g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            synchronized(lock) {
                // Too late if the attempt was given up meanwhile
                if (link !== this || _state.value != ConnectionState.Connecting) return
                _state.value = ConnectionState.Connected
            }
            ready.complete(Unit)
        }

        // API 33+
        override fun onCharacteristicRead(
            g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray, status: Int,
        ) = operations.onAnswer(key(GattOperationKind.Read, ch), status, value)

        // API 31/32
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicRead(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) {
            @Suppress("DEPRECATION")
            operations.onAnswer(key(GattOperationKind.Read, ch), status, ch.value?.copyOf())
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, ch: BluetoothGattCharacteristic, status: Int) =
            operations.onAnswer(key(GattOperationKind.Write, ch), status)

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) =
            operations.onAnswer(key(GattOperationKind.DescriptorWrite, d.characteristic, d), status)

        // API 33+
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) =
            notify(ch, value)

        // API 31/32
        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            notify(ch, ch.value?.copyOf() ?: return)
        }

        /** Passes a reported value on, unless this link is not the current one any more. */
        private fun notify(ch: BluetoothGattCharacteristic, value: ByteArray) {
            if (link === this)
                _notifications.tryEmit(BleNotification(ch.uuid.toString(), value))
        }
    }

    private fun key(
        kind: GattOperationKind,
        characteristic: BluetoothGattCharacteristic,
        descriptor: BluetoothGattDescriptor? = null,
    ) = GattOperationKey(kind, characteristic.uuid.toString(), descriptor?.uuid?.toString())

    override suspend fun connect() {
        if (_state.value == ConnectionState.Connected) return
        var last: Exception? = null
        repeat(CONNECT_ATTEMPTS) { attempt ->
            try {
                connectOnce()
                return
            } catch (e: ConnectGivenUpException) {
                // Device off or out of reach: retrying here would only multiply the wait.
                // The controller's connection loop retries with its own pauses instead.
                // Or [disconnect] was called meanwhile: then nobody wants the connection any more.
                throw e
            } catch (e: BleException) {
                // Sporadic GATT errors (status 133 etc.) usually succeed on a quick retry
                last = e
                if (attempt < CONNECT_ATTEMPTS - 1) delay(CONNECT_RETRY_DELAY_MS)
            }
        }
        throw last ?: BleException("Connection failed")
    }

    /**
     * One connection attempt. Every way out without a connection releases the GATT client and
     * reports [ConnectionState.Disconnected]: before issue #10, a refused `connectGatt` (Bluetooth
     * off) left the state at "connecting", which hid "connect now" until the next automatic try, and
     * a failed service discovery kept its GATT client open while the next attempt opened another one.
     */
    @Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation") // releases on any failure, then rethrows (cancellation included)
    private suspend fun connectOnce() {
        // Normally there is none left; one that is still ending gets the time to do so
        link?.let { old ->
            if (_state.value != ConnectionState.Disconnecting)
                hangUp(old, BleException("Replaced by a new connection"))
            old.ended.join()
        }
        val attempt = Link()
        synchronized(lock) {
            link = attempt
            _state.value = ConnectionState.Connecting
        }
        try {
            attempt.gatt = device().connectGatt(context, false, attempt, BluetoothDevice.TRANSPORT_LE)
                ?: throw BleException("connectGatt refused (Bluetooth off?)")
            try {
                withTimeout(CONNECT_TIMEOUT_MS) { attempt.ready.await() }
            } catch (e: TimeoutCancellationException) {
                throw ConnectGivenUpException("Timeout while connecting")
            }
        } catch (e: Throwable) {
            // No operation ran on this link yet, so there is no need to wait for the end
            runCatching { attempt.gatt?.disconnect() }
            end(attempt, BleException("Connection failed", e))
            throw e
        }
    }

    /**
     * Ends [link] in an orderly way: disconnect, wait for Android to report it (at most [timeoutMs]),
     * close. Runs in [scope] and returns at once, so it is completed even if the caller is cancelled;
     * [Link.ended] tells when it is done. Operations fail from now on with [error]. A second call for the same
     * link starts nothing new.
     */
    private fun hangUp(link: Link, error: BleException, timeoutMs: Long = DISCONNECT_TIMEOUT_MS) {
        val first = synchronized(lock) {
            if (this.link === link)
                _state.value = ConnectionState.Disconnecting
            !link.hangingUp.also { link.hangingUp = true }
        }
        link.ready.completeExceptionally(error)
        link.operations.close(error)
        // The first call decides how long to wait: a "disconnect" right after a timed-out operation must not
        // close the client earlier than that operation needs
        if (!first)
            return
        scope.launch {
            runCatching { link.gatt?.disconnect() }
            withTimeoutOrNull(timeoutMs) { link.ended.join() }
            end(link, error)
        }
    }

    /**
     * [link] is over: closes its GATT client, fails whatever still waits for it, and reports
     * "disconnected" unless a newer link has taken over. Calling it again does nothing.
     */
    private fun end(link: Link, error: BleException) {
        link.ready.completeExceptionally(error)
        link.operations.close(error)
        val gatt = link.gatt
        link.gatt = null
        runCatching { gatt?.close() }
        synchronized(lock) {
            if (this.link === link) {
                this.link = null
                _state.value = ConnectionState.Disconnected
            }
        }
        link.ended.complete(Unit)
    }

    /**
     * Bluetooth is going off: fail whatever waits, release the GATT client and report
     * "disconnected", so the controller can wait for Bluetooth instead of a callback that may never
     * come.
     */
    internal fun onAdapterOff() {
        link?.let { end(it, BleException("Bluetooth turned off")) }
    }

    override suspend fun disconnect() {
        val link = link ?: return
        hangUp(link, ConnectGivenUpException("Disconnected by the app"))
        link.ended.join()
    }

    override fun hasCharacteristic(uuid: String): Boolean = findCharacteristic(uuid) != null

    private fun findCharacteristic(uuid: String): BluetoothGattCharacteristic? {
        val g = link?.gatt ?: return null
        val target = UUID.fromString(uuid)
        return g.services.firstNotNullOfOrNull { it.getCharacteristic(target) }
    }

    private fun requireCharacteristic(uuid: String) =
        findCharacteristic(uuid) ?: throw BleException("Characteristic $uuid not found")

    /**
     * Runs an operation in the queue of the current link: [start] triggers it (false = Android refused
     * it), then its callback is awaited. Returns the value read (read only).
     */
    private suspend fun gattOp(name: String, key: GattOperationKey, start: (BluetoothGatt) -> Boolean): ByteArray? {
        val link = link ?: throw BleException("Not connected")
        val gatt = link.gatt ?: throw BleException("Not connected")
        return link.operations.run(name, key) { start(gatt) }
    }

    override suspend fun read(uuid: String): ByteArray {
        val ch = requireCharacteristic(uuid)
        // Checked here, because a refused start would end the link
        if (ch.properties and BluetoothGattCharacteristic.PROPERTY_READ == 0)
            throw BleException("Characteristic $uuid cannot be read")
        return gattOp("Read $uuid", key(GattOperationKind.Read, ch)) { it.readCharacteristic(ch) } ?: ByteArray(0)
    }

    override suspend fun write(uuid: String, data: ByteArray, withResponse: Boolean) {
        val ch = requireCharacteristic(uuid)
        // Checked here, because a refused start would end the link
        if (ch.properties and WRITABLE == 0)
            throw BleException("Characteristic $uuid cannot be written")
        // "Without response" only if the characteristic offers it; otherwise Android refuses
        val canNoResponse = ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        val type = if (!withResponse && canNoResponse) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT

        gattOp("Write $uuid", key(GattOperationKind.Write, ch)) { g ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(ch, data, type) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    ch.writeType = type
                    ch.value = data
                    g.writeCharacteristic(ch)
                }
            }
        }
    }

    /**
     * Enables notifications: register locally and additionally write the CCCD descriptor (0x2902)
     * on the device. Only then does the device actually send.
     */
    override suspend fun enableNotifications(uuid: String) {
        val ch = requireCharacteristic(uuid)
        val descriptor = ch.getDescriptor(CCCD) ?: throw BleException("No CCCD for $uuid")
        val value = if (ch.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE

        gattOp("Notify $uuid", key(GattOperationKind.DescriptorWrite, ch, descriptor)) { g ->
            if (!g.setCharacteristicNotification(ch, true)) return@gattOp false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    descriptor.value = value
                    g.writeDescriptor(descriptor)
                }
            }
        }
    }

    private companion object {
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        const val WRITABLE =
            BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        const val CONNECT_ATTEMPTS = 3
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val OP_TIMEOUT_MS = 5_000L
    }
}

/** A connect attempt that is not worth a quick retry: no answer in time, or ended by [AndroidBleConnection.disconnect]. */
private class ConnectGivenUpException(message: String) : BleException(message)
