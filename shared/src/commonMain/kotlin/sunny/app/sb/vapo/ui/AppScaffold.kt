package sunny.app.sb.vapo.ui

import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import sunny.app.sb.vapo.ui.tour.behindTour

/**
 * One main destination of the app.
 *
 * @property modifier for the item in the bar or rail (e.g. a tour target)
 */
data class AppTab(
    val label: String,
    val icon: ImageVector,
    val selected: Boolean,
    val onClick: () -> Unit,
    val modifier: Modifier = Modifier,
)

/**
 * The frame of the app with its main navigation: a bar at the bottom in portrait, a rail at the
 * left edge in landscape ([wide], more height for the content), nothing while a full screen task
 * such as the editor is open ([navigationShown] false).
 */
@Composable
fun AppScaffold(
    tabs: List<AppTab>,
    wide: Boolean,
    navigationShown: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val behindTour = Modifier.behindTour()
    NavigationSuiteScaffold(
        navigationSuiteItems = {
            tabs.forEach { tab ->
                item(
                    selected = tab.selected,
                    onClick = tab.onClick,
                    icon = { VIcon(tab.icon, size = 24.dp) },
                    label = { Text(tab.label) },
                    modifier = behindTour.then(tab.modifier),
                )
            }
        },
        modifier = modifier,
        layoutType = when {
            !navigationShown -> NavigationSuiteType.None
            wide -> NavigationSuiteType.NavigationRail
            else -> NavigationSuiteType.NavigationBar
        },
        content = content,
    )
}
