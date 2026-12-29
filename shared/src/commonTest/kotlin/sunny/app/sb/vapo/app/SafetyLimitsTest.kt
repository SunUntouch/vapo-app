package sunny.app.sb.vapo.app

import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.device.HeatMode
import sunny.app.sb.vapo.device.VaporizerState
import sunny.app.sb.vapo.device.effectiveTarget
import sunny.app.sb.vapo.device.limitedTarget
import sunny.app.sb.vapo.device.offsetOf
import sunny.app.sb.vapo.protocol.VentyProtocol
import sunny.app.sb.vapo.protocol.VolcanoProtocol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The pure helpers behind the target limit (Safety.kt): boost offsets, limited targets, defaults. */
class SafetyLimitsTest {

    private val venty = VaporizerState(targetTemp = 190.0, boostOffset = 10, superBoostOffset = 15)

    @Test
    fun offsetOfCountsOnlyTheBoostModes() {
        assertEquals(0, venty.offsetOf(HeatMode.Off))
        assertEquals(0, venty.offsetOf(HeatMode.Normal))
        assertEquals(10, venty.offsetOf(HeatMode.Boost))
        // Superboost adds both offsets, as measured on the real Venty (inbox/vapo-app#97)
        assertEquals(25, venty.offsetOf(HeatMode.SuperBoost))
    }

    @Test
    fun offsetOfIsZeroWhileTheOffsetIsUnknown() {
        val unknown = VaporizerState(targetTemp = 190.0)
        assertEquals(0, unknown.offsetOf(HeatMode.Boost))
        assertEquals(0, unknown.offsetOf(HeatMode.SuperBoost))
    }

    @Test
    fun effectiveTargetAddsTheOffsetOfTheCurrentMode() {
        assertEquals(190.0, venty.copy(heatMode = HeatMode.Normal).effectiveTarget())
        assertEquals(200.0, venty.copy(heatMode = HeatMode.Boost).effectiveTarget())
        assertEquals(215.0, venty.copy(heatMode = HeatMode.SuperBoost).effectiveTarget())
        assertNull(VaporizerState(heatMode = HeatMode.Boost, boostOffset = 10).effectiveTarget())
    }

    @Test
    fun limitedTargetKeepsTheBoostBelowTheLimit() {
        // Superboost lifts by 10 + 15: a limit of 200 allows a target of at most 175
        val superBoost = venty.copy(heatMode = HeatMode.SuperBoost)
        assertEquals(175.0, limitedTarget(superBoost, 200.0, 40.0))
        assertTrue(superBoost.copy(targetTemp = 175.0).effectiveTarget()!! <= 200.0)
        // Normal mode: the limit itself
        assertEquals(200.0, limitedTarget(venty.copy(heatMode = HeatMode.Normal), 200.0, 40.0))
    }

    @Test
    fun limitedTargetRoundsDownToWholeDegrees() {
        assertEquals(189.0, limitedTarget(venty.copy(heatMode = HeatMode.Boost), 199.9, 40.0))
    }

    @Test
    fun limitedTargetNeverGoesBelowTheDeviceMinimum() {
        assertEquals(40.0, limitedTarget(venty.copy(heatMode = HeatMode.SuperBoost), 50.0, 40.0))
    }

    @Test
    fun deviceMaxFollowsTheProtocol() {
        assertEquals(VolcanoProtocol.MAX_TEMP, SafetySettings.deviceMax(DeviceModel.VolcanoHybrid))
        assertEquals(VentyProtocol.MAX_TEMP, SafetySettings.deviceMax(DeviceModel.Venty))
        assertNull(SafetySettings.deviceMax(DeviceModel.Unknown))
    }

    @Test
    fun defaultLimitIsBelowTheDeviceMaximum() {
        for (model in listOf(DeviceModel.VolcanoHybrid, DeviceModel.Venty)) {
            val limit = SafetySettings.defaultMaxTarget(model)!!
            assertTrue(limit < SafetySettings.deviceMax(model)!!, "$model")
            assertTrue(limit >= SafetySettings.LIMIT_LOWEST, "$model")
        }
    }

    @Test
    fun maxTargetForUsesThePerDeviceValueOrTheDefault() {
        val off = SafetySettings(maxTargetC = mapOf("A" to 180.0))
        assertNull(off.maxTargetFor("A", DeviceModel.Venty))
        val on = off.copy(maxTargetOn = true)
        assertEquals(180.0, on.maxTargetFor("A", DeviceModel.Venty))
        assertEquals(SafetySettings.defaultMaxTarget(DeviceModel.Venty), on.maxTargetFor("B", DeviceModel.Venty))
    }
}
