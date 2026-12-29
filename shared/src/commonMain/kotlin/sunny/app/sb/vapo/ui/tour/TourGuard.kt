package sunny.app.sb.vapo.ui.tour

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.invalidateSemantics
import androidx.compose.ui.node.traverseAncestors
import androidx.compose.ui.node.traverseDescendants
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.setProgress

/*
 * What lies behind the scrim is out of reach for everybody, not only for a finger (inbox/vapo-app#149): a screen reader
 * and the keyboard do not care about a drawing on top, and a control back there may heat a real device.
 *
 *   finger, mouse    the blockers of the overlay (TourOverlay.kt)
 *   screen reader    [TourContent] takes the whole app out of its reach; while an element is usable, [behindTour] does
 *                    that for everything beside it, piece by piece: Compose can hide an element with all it contains,
 *                    but not "all but one"
 *   keyboard         the focus only moves between the card and the usable element (Tab)
 */

/** The app the tour runs over; [TourOverlay] lies on top of it. Without a tour it changes nothing. */
@Composable
fun TourContent(targets: TourTargets, content: @Composable () -> Unit) {
    val focusManager = LocalFocusManager.current
    val stray = targets.dimmed && targets.appFocused && !targets.usableFocused
    LaunchedEffect(stray) {
        // Fails while the user touches the screen, where a button takes no focus
        if (stray && !targets.nextFocus.requestFocus())
            focusManager.clearFocus(force = true)
    }
    Box(
        Modifier.fillMaxSize()
            .then(TourContentElement)
            .then(if (targets.dimmed && targets.usable == null) Modifier.clearAndSetSemantics { } else Modifier)
            .onFocusChanged { targets.appFocused = it.hasFocus }
            .onPreviewKeyEvent { targets.dimmed && targets.appFocused && !targets.usableFocused && it.key !in ALWAYS_WORKING }
            .focusProperties {
                onEnter = {
                    if (targets.dimmed && requestedFocusDirection.isMove)
                        cancelFocusChange()
                }
            }
            .focusGroup(),
    ) { content() }
}

/** Keys that are no use of the element with the focus. */
private val ALWAYS_WORKING = setOf(Key.Back, Key.Escape, Key.VolumeUp, Key.VolumeDown, Key.VolumeMute)

/** Moved by a key, not asked for by the code. */
private val FocusDirection.isMove: Boolean get() = this != FocusDirection.Enter && this != FocusDirection.Exit

/** One of the two places the keyboard can be in during a tour: Tab at its end goes on in the other one. */
internal fun Modifier.tourFocusPlace(focusManager: FocusManager, goOn: (forward: Boolean) -> Unit): Modifier = this
    .onPreviewKeyEvent { event ->
        if (event.key != Key.Tab)
            return@onPreviewKeyEvent false
        val forward = !event.isShiftPressed
        if (event.type == KeyEventType.KeyDown && !focusManager.moveFocus(if (forward) FocusDirection.Next else FocusDirection.Previous))
            goOn(forward)
        true
    }
    .focusProperties {
        onExit = {
            if (requestedFocusDirection.isMove)
                cancelFocusChange()
        }
    }
    .focusGroup()

/** Tab on the card: to the usable element, or around the card when there is none the keyboard could use. */
internal fun TourTargets.leaveCard(forward: Boolean) {
    if (usable != null && usableFocus.requestFocus(FocusDirection.Enter))
        return
    if (forward) cardFocus.requestFocus(FocusDirection.Enter) else nextFocus.requestFocus(FocusDirection.Enter)
}

/** Tab on the usable element: back to the card. */
internal fun TourTargets.leaveUsable(forward: Boolean) {
    if (forward) cardFocus.requestFocus(FocusDirection.Enter) else nextFocus.requestFocus(FocusDirection.Enter)
}

/** The focus rules of the usable element. */
internal fun Modifier.usableFocus(targets: TourTargets, focusManager: FocusManager): Modifier = this
    .onFocusChanged { targets.usableFocused = it.hasFocus }
    .focusRequester(targets.usableFocus)
    .tourFocusPlace(focusManager, targets::leaveUsable)

/**
 * Hides this element from a screen reader while the tour leaves only another one usable. It stays when the usable
 * element is inside it or around it; an element around the usable one only loses its own actions.
 *
 * The building blocks of the pages have it already (cards of a list, switches, icon buttons, choices, top bar). A
 * control of its own on a page the tour shows needs it as the FIRST modifier; `TourNextTest` finds the ones without.
 */
@Composable
fun Modifier.behindTour(): Modifier {
    val usable = LocalTourTargets.current?.usable ?: return this
    return this then BehindTourElement(usable)
}

private data class BehindTourElement(val usable: String) : ModifierNodeElement<BehindTourNode>() {
    override fun create() = BehindTourNode(usable)

    override fun update(node: BehindTourNode) {
        node.usable = usable
        node.invalidateSemantics()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "behindTour"
        properties["usable"] = usable
    }
}

private class BehindTourNode(var usable: String) : Modifier.Node(), SemanticsModifierNode, TraversableNode {
    override val traverseKey: Any get() = BehindTourKey

    private enum class Place { Hidden, AroundUsable, Untouched }

    private fun place(): Place {
        var inApp = false
        // In a dialog or menu of the app: that is a window of its own, in front of the tour
        traverseAncestors(TourContentKey) { inApp = true; false }
        if (!inApp)
            return Place.Untouched
        var inside = false
        traverseAncestors(TourTargetKey) { inside = (it as TourTargetNode).id == usable; !inside }
        if (inside)
            return Place.Untouched
        var around = false
        traverseDescendants(TourTargetKey) {
            around = (it as TourTargetNode).id == usable
            if (around) TraversableNode.Companion.TraverseDescendantsAction.CancelTraversal
            else TraversableNode.Companion.TraverseDescendantsAction.ContinueTraversal
        }
        return if (around) Place.AroundUsable else Place.Hidden
    }

    override val shouldClearDescendantSemantics: Boolean get() = isAttached && place() == Place.Hidden

    override fun SemanticsPropertyReceiver.applySemantics() {
        val own = this as? SemanticsConfiguration ?: return
        if (!isAttached || place() != Place.AroundUsable)
            return
        // An action cannot be taken away again, only answered with "not done"
        if (SemanticsActions.OnClick in own)
            onClick { false }
        if (SemanticsActions.OnLongClick in own)
            onLongClick { false }
        if (SemanticsActions.SetProgress in own)
            setProgress { false }
        if (SemanticsActions.CustomActions in own)
            customActions = emptyList()
    }
}

/** Tells [BehindTourNode] where the element marked with [id] is. */
internal data class TourTargetElement(val id: String) : ModifierNodeElement<TourTargetNode>() {
    override fun create() = TourTargetNode(id)

    override fun update(node: TourTargetNode) {
        node.id = id
        node.tellAround()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "tourTarget"
        properties["id"] = id
    }
}

internal class TourTargetNode(var id: String) : Modifier.Node(), TraversableNode {
    override val traverseKey: Any get() = TourTargetKey

    override fun onAttach() = tellAround()

    override fun onDetach() = tellAround()

    /** The elements around this one are to look again whether they contain the usable one. */
    fun tellAround() = traverseAncestors(BehindTourKey) { (it as BehindTourNode).invalidateSemantics(); true }
}

private data object TourContentElement : ModifierNodeElement<TourContentNode>() {
    override fun create() = TourContentNode()
    override fun update(node: TourContentNode) = Unit
    override fun InspectorInfo.inspectableProperties() {
        name = "tourContent"
    }
}

private class TourContentNode : Modifier.Node(), TraversableNode {
    override val traverseKey: Any get() = TourContentKey
}

private data object BehindTourKey
private data object TourTargetKey
private data object TourContentKey
