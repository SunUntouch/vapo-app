package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import sunny.app.sb.vapo.ui.tour.behindTour

/**
 * The head of a page: title, on sub pages a back arrow at the top left ([onBack]) or, on a page
 * that is a task of its own (the editor), a close cross ([onClose]), and the actions of the page on
 * the right.
 *
 * It sits inside the scaffold, which already keeps the system bars free, so it has no insets of
 * its own. Place it above the scrolling content, without horizontal padding around it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VapoTopBar(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = { Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = Modifier.behindTour().then(modifier),
        navigationIcon = {
            onBack?.let { IconAction(VapoIcons.ArrowBack, strings.back, it, tint = MaterialTheme.colorScheme.onSurface) }
            onClose?.let { IconAction(VapoIcons.Close, strings.close, it, tint = MaterialTheme.colorScheme.onSurface) }
        },
        actions = actions,
        windowInsets = WindowInsets(0, 0, 0, 0),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
    )
}
