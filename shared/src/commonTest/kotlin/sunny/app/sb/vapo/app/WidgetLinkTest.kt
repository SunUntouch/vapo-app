package sunny.app.sb.vapo.app

import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.i18n.De
import sunny.app.sb.vapo.i18n.En
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertFalse

class WidgetLinkTest {
    @Test
    fun noActiveDeviceIsNotConnectedEvenWhileRetrying() {
        assertEquals(WidgetLink.NotConnected, widgetLink(null, retrying = true))
    }

    @Test
    fun connectedAndConnectingWinOverRetry() {
        assertEquals(WidgetLink.Connected, widgetLink(ConnectionState.Connected, retrying = true))
        assertEquals(WidgetLink.Connecting, widgetLink(ConnectionState.Connecting, retrying = true))
    }

    @Test
    fun disconnectedWhileRetryingIsFailed() {
        assertEquals(WidgetLink.FailedRetrying, widgetLink(ConnectionState.Disconnected, retrying = true))
        assertEquals(WidgetLink.NotConnected, widgetLink(ConnectionState.Disconnected, retrying = false))
        assertEquals(WidgetLink.NotConnected, widgetLink(ConnectionState.Disconnecting, retrying = false))
    }

    @Test
    fun everyStateHasItsOwnTextWithoutSeconds() {
        for (s in listOf(En, De)) {
            val texts = WidgetLink.entries.map { it.describe(s) }
            assertEquals(texts.size, texts.toSet().size, texts.toString())
            texts.forEach { assertFalse(it.any(Char::isDigit), it) }
            assertNotEquals(WidgetLink.NotConnected.describe(s), WidgetLink.FailedRetrying.describe(s))
        }
    }
}
