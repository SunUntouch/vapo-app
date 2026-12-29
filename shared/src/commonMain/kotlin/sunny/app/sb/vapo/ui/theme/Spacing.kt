package sunny.app.sb.vapo.ui.theme

import androidx.compose.ui.unit.dp

/**
 * Distances on a 4 dp grid. Always in dp, never sp, so they do not grow with a 200 % font.
 * Older screens still use literal values; they move to these while they are rebuilt.
 */
object Spacing {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 24.dp

    /** Distance of page content to the screen edge. */
    val screenEdge = l

    /** Inner padding of cards. */
    val cardPadding = l

    /** Gap between two cards or groups. */
    val betweenCards = m

    /** Gap between the buttons of one connected group, and between the rows of a list group. */
    val groupGap = 2.dp
}
