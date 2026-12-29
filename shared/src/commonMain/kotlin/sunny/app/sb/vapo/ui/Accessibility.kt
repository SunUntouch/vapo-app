package sunny.app.sb.vapo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * What screen readers (TalkBack, Narrator) say about controls whose look alone tells what they are or how they stand
 * (inbox/vapo-app#146).
 */

/** Smallest size of anything to tap, as in the Android guidelines. */
internal val MIN_TOUCH_TARGET = 48.dp

/**
 * What a screen reader says for the place of a slider: [value] with its unit, or the sentence that stands above the slider
 * ("Warn after 30 min"). Without it only a percentage is read, which is another number than the one on the screen.
 *
 * @param name what the slider changes, needed when [value] alone does not say it
 */
internal fun Modifier.sliderText(value: String, name: String? = null): Modifier = semantics {
    stateDescription = value
    if (name != null)
        contentDescription = name
}

/** Says for something that folds whether it is [open]; the arrow only shows it. */
@Composable
internal fun Modifier.foldState(open: Boolean): Modifier {
    val state = if (open) strings.stateOpen else strings.stateFolded
    return semantics { stateDescription = state }
}

/** A heading that shows or hides what is below it. */
@Composable
internal fun Modifier.foldable(open: Boolean, onToggle: () -> Unit): Modifier =
    clickable(role = Role.Button, onClickLabel = if (open) strings.groupCollapse else strings.groupExpand, onClick = onToggle).foldState(open)

/**
 * One option of a choice that shows only a picture or a color: [label] is what screen readers say. The options stand in a
 * `Modifier.selectableGroup`.
 *
 * @param size of the whole area to tap; [content] is centered in it
 */
@Composable
internal fun PictureChoice(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = MIN_TOUCH_TARGET,
    content: @Composable () -> Unit,
) = Box(
    modifier.size(size).clip(CircleShape).selectable(selected, role = Role.RadioButton, onClick = onClick).semantics { contentDescription = label },
    contentAlignment = Alignment.Center,
) { content() }
