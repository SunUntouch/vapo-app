package sunny.app.sb.vapo.app

import sunny.app.sb.vapo.ble.ConnectionState
import sunny.app.sb.vapo.i18n.Strings

/** Connection state of a bound widget, shown as the color of its status dot and read out by screen readers. */
enum class WidgetLink { Connected, Connecting, FailedRetrying, NotConnected }

/**
 * The [WidgetLink] of a bound widget. [connection] is the state of its device, or null when the
 * device is not the active one; [retrying] is true while the app waits for the next connection try.
 */
fun widgetLink(connection: ConnectionState?, retrying: Boolean): WidgetLink = when {
    connection == null -> WidgetLink.NotConnected
    connection == ConnectionState.Connected -> WidgetLink.Connected
    connection == ConnectionState.Connecting -> WidgetLink.Connecting
    retrying -> WidgetLink.FailedRetrying
    else -> WidgetLink.NotConnected
}

/** Screen reader text of the status dot; names no seconds, so it does not change with every tick. */
fun WidgetLink.describe(s: Strings): String = when (this) {
    WidgetLink.Connected -> s.connection(ConnectionState.Connected)
    WidgetLink.Connecting -> s.connection(ConnectionState.Connecting)
    WidgetLink.FailedRetrying -> s.widgetLinkRetrying
    WidgetLink.NotConnected -> s.notConnected
}
