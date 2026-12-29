package sunny.app.sb.vapo.app

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LockScreenPolicyTest {
    @Test fun tileHeaterOnNeedsUnlock() = assertTrue(needsUnlock(LockedAction.TileHeaterOn))
    @Test fun tileConnectAndHeatNeedsUnlock() = assertTrue(needsUnlock(LockedAction.TileConnectAndHeat))
    @Test fun tileHeaterOffIsImmediate() = assertFalse(needsUnlock(LockedAction.TileHeaterOff))
    @Test fun notificationPlusNeedsUnlock() = assertTrue(needsUnlock(LockedAction.NotificationPlus))
    @Test fun notificationContinueNeedsUnlock() = assertTrue(needsUnlock(LockedAction.NotificationContinue))
    @Test fun notificationMinusIsImmediate() = assertFalse(needsUnlock(LockedAction.NotificationMinus))
    @Test fun notificationHeaterOffIsImmediate() = assertFalse(needsUnlock(LockedAction.NotificationHeaterOff))
    @Test fun notificationStopIsImmediate() = assertFalse(needsUnlock(LockedAction.NotificationStop))
    @Test fun notificationDisconnectIsImmediate() = assertFalse(needsUnlock(LockedAction.NotificationDisconnect))
    @Test fun safetyKeepHeatingNeedsUnlock() = assertTrue(needsUnlock(LockedAction.SafetyKeepHeating))
    @Test fun safetyHeaterOffIsImmediate() = assertFalse(needsUnlock(LockedAction.SafetyHeaterOff))
}
