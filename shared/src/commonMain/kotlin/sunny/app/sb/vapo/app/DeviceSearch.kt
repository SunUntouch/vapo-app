package sunny.app.sb.vapo.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import sunny.app.sb.vapo.ble.BlePlatform
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.sim.DemoBlePlatform

/** A supported device found during the scan. */
data class FoundDevice(
    val address: String,
    val name: String,
    val rssi: Int,
    val model: DeviceModel,
)

/** The search for devices nearby: at most one scan at a time and the list of what it found. */
internal class DeviceSearch(
    private val platform: BlePlatform,
    private val scope: CoroutineScope,
    private val report: (AppMessage) -> Unit,
) {
    private val _found = MutableStateFlow<List<FoundDevice>>(emptyList())
    val found: StateFlow<List<FoundDevice>> = _found.asStateFlow()

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()

    private var job: Job? = null

    /**
     * Searches for [durationMs], unless a search is running. Only known models end up in [found]; devices
     * seen several times are merged by address (RSSI updated).
     */
    fun start(durationMs: Long = SEARCH_MS) {
        if (job?.isActive == true) return
        job = scope.launch {
            _scanning.value = true
            try {
                withTimeout(durationMs) {
                    platform.scanner.scan().collect { adv ->
                        val model = DeviceModel.fromAdvertisedName(adv.name)
                        if (model == DeviceModel.Unknown) return@collect
                        val dev = FoundDevice(adv.address, adv.name ?: adv.address, adv.rssi, model)
                        _found.update { list ->
                            (list.filterNot { it.address == dev.address } + dev).sortedBy { it.name }
                        }
                    }
                }
            } catch (_: TimeoutCancellationException) {
                // scan duration elapsed
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(AppMessage.ScanFailed(e.detail()))
            } finally {
                _scanning.value = false
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    /** Clears the list and searches again. */
    fun restart() {
        stop()
        _found.value = emptyList()
        start()
    }

    /**
     * The tour listed the demo devices in the search; afterwards they only show while the demo setting
     * is on. A search that is running (the scan screen starts one as soon as the tour's device is gone,
     * before this cleanup ends) starts anew, so the platform decides again.
     */
    fun forgetDemoDevices() {
        val wasScanning = job?.isActive == true
        _found.update { list -> list.filterNot { DemoBlePlatform.isDemo(it.address) } }
        if (wasScanning) {
            stop()
            start()
        }
    }

    private companion object {
        const val SEARCH_MS = 15_000L
    }
}
