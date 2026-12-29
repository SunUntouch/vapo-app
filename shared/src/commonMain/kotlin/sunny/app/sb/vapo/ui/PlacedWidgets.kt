package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import sunny.app.sb.vapo.device.DeviceModel
import sunny.app.sb.vapo.settings.AppSettings
import sunny.app.sb.vapo.workflow.WorkflowRepository

/** A home screen widget the platform reports: its [id] and whether it is the favorites widget. */
data class PlacedWidget(val id: Int, val favorites: Boolean)

/**
 * Widget support of the platform for the device sheets: the placed widgets (read when needed,
 * they change outside the app) and the workflows to choose from.
 */
class WidgetSupport(val placed: () -> List<PlacedWidget>, val workflows: WorkflowRepository)

/** Provided by the app where the platform has home screen widgets; null = none. */
val LocalWidgetSupport = staticCompositionLocalOf<WidgetSupport?> { null }

/** Why a favorites widget shows nothing; each case gets its own hint (inbox/vapo-app#40). */
enum class FavoritesEmpty {
    /** No workflow carries the star yet. */
    NoStars,

    /** Starred workflows fit the device, but all of them are hidden in this widget. */
    AllHidden,

    /** Starred workflows exist, but none fits the widget's device. */
    NoneForDevice,
}

/**
 * The reason from three counts: all [starred] workflows, those [fitting] the widget's device and
 * those [shown] (fitting and not hidden). Null when something is shown.
 */
fun favoritesEmptyReason(starred: Int, fitting: Int, shown: Int): FavoritesEmpty? = when {
    shown > 0 -> null
    starred == 0 -> FavoritesEmpty.NoStars
    fitting == 0 -> FavoritesEmpty.NoneForDevice
    else -> FavoritesEmpty.AllHidden
}

/**
 * The widgets of the device at [address] on the "Notifications and widgets" settings page: those bound to it, and favorites widgets
 * that follow the active device (marked). For each, its favorites with a tick; untick = the widget
 * leaves it out (it stays a favorite). Nothing is shown without such widgets or favorites.
 *
 * Ticks are rows with a toggle (the checkbox only shows the state), like [SwitchRow]: controls
 * inside cards in a sheet froze the sheet on HyperOS.
 */
@Composable
fun DeviceWidgetsCard(
    address: String,
    model: DeviceModel,
    settings: AppSettings,
    onUpdate: ((AppSettings) -> AppSettings) -> Unit,
    /** Heading of the card, e.g. "Widgets · Volcano". */
    title: String = strings.deviceWidgetsTitle,
) {
    val support = LocalWidgetSupport.current ?: return
    val s = strings
    val all by support.workflows.workflows.collectAsState()
    // Read again on coming back: widgets are placed on the home screen while this page waits behind it
    val visible = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.RESUMED)
    val placed = remember(settings.widgetDevices, visible) { support.placed() }
    val widgets = placed.filter { w ->
        val bound = settings.widgetDevices[w.id.toString()]
        // Control widgets without a device show no favorites; favorites widgets follow the active device
        bound == address || (bound == null && w.favorites)
    }
    val favorites = all.filter { it.favorite && (it.model == null || it.model == model) }
    if (widgets.isEmpty() || favorites.isEmpty())
        return
    Card(Modifier.fillMaxWidth(), colors = vapoCardColors()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(s.deviceWidgetsHint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            widgets.forEachIndexed { index, widget ->
                if (index > 0)
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                // Numbered when there are several of a kind
                val sameKind = widgets.filter { it.favorites == widget.favorites }
                val number = if (sameKind.size > 1) " " + (sameKind.indexOf(widget) + 1) else ""
                val follows = settings.widgetDevices[widget.id.toString()] == null
                SubHeader((if (widget.favorites) s.widgetKindFavorites else s.widgetKindControl) + number + if (follows) " · " + s.widgetFollowsActive else "")
                val key = widget.id.toString()
                val hidden = settings.widgetHidden[key].orEmpty()
                favorites.forEach { w ->
                    val shown = w.id !in hidden
                    Row(
                        Modifier.fillMaxWidth().toggleable(value = shown, role = Role.Checkbox) { on ->
                            onUpdate {
                                val now = it.widgetHidden[key].orEmpty().let { set -> if (on) set - w.id else set + w.id }
                                it.copy(widgetHidden = if (now.isEmpty()) it.widgetHidden - key else it.widgetHidden + (key to now))
                            }
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = shown, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                        Text(w.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
