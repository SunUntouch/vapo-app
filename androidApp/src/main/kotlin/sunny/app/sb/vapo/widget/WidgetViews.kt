package sunny.app.sb.vapo.widget

import android.app.PendingIntent
import android.content.Context
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import kotlin.math.roundToInt
import sunny.app.sb.vapo.R
import sunny.app.sb.vapo.app.WidgetLink
import sunny.app.sb.vapo.ui.ButtonColors
import sunny.app.sb.vapo.ui.FittedText
import sunny.app.sb.vapo.ui.rowLabelDp
import sunny.app.sb.vapo.ui.visibleOn

/*
 * Building blocks of the widget layouts, used by [VapoWidgets]. Android 12+ applies new views with the same layout onto
 * the old ones, so each of them sets every value it is responsible for, also when it hides its view.
 */

internal fun RemoteViews.tint(id: Int, color: Int) =
    setColorStateList(id, "setBackgroundTintList", ColorStateList.valueOf(color))

/** Margin of view [id] in dp on side [type] (RemoteViews.MARGIN_…). */
internal fun RemoteViews.margin(id: Int, type: Int, dp: Int) =
    setViewLayoutMargin(id, type, dp.toFloat(), TypedValue.COMPLEX_UNIT_DIP)

/** An icon button in [colors] with its click, or hidden when [onClick] is null. */
internal fun RemoteViews.iconButton(
    id: Int,
    colors: ButtonColors,
    onClick: PendingIntent?,
    icon: Int? = null,
    /** Read out by screen readers, the button shows no text. */
    label: String? = null,
) {
    if (onClick == null) {
        setViewVisibility(id, View.GONE)
        return
    }
    setViewVisibility(id, View.VISIBLE)
    if (icon != null)
        setImageViewResource(id, icon)
    if (label != null)
        setContentDescription(id, label)
    tint(id, colors.background)
    setColorStateList(id, "setImageTintList", ColorStateList.valueOf(colors.content))
    setOnClickPendingIntent(id, onClick)
}

/** The wide text button ("connect", "choose device") with [icon] in front, or hidden when [onClick] is null. */
internal fun RemoteViews.connectButton(icon: Int, text: String, colors: ButtonColors, onClick: PendingIntent?) {
    if (onClick == null) {
        setViewVisibility(R.id.conn1, View.GONE)
        return
    }
    setViewVisibility(R.id.conn1, View.VISIBLE)
    setImageViewResource(R.id.conn1_icon, icon)
    setColorStateList(R.id.conn1_icon, "setImageTintList", ColorStateList.valueOf(colors.content))
    setTextViewText(R.id.conn1_text, text)
    setTextColor(R.id.conn1_text, colors.content)
    tint(R.id.conn1, colors.background)
    setOnClickPendingIntent(R.id.conn1, onClick)
}

internal fun px(context: Context, dp: Int) = (dp * context.resources.displayMetrics.density).roundToInt()

/** [dp] of a text line, grown with the system font size (a larger font makes the lines taller). */
internal fun textLine(context: Context, dp: Int) = (dp * context.resources.configuration.fontScale).roundToInt()

/** How much larger the system shows a text of [sp] than normal (from Android 14 on less for large texts). */
internal fun textScale(context: Context, sp: Float): Float {
    val metrics = context.resources.displayMetrics
    return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, metrics) / metrics.density / sp
}

/** Shows [text] in its size, or sets the view to [hidden] when it is null (invisible keeps its place). */
internal fun RemoteViews.fitted(id: Int, text: FittedText?, hidden: Int = View.INVISIBLE) {
    setViewVisibility(id, if (text != null) View.VISIBLE else hidden)
    setTextViewText(id, text?.text.orEmpty())
    if (text != null)
        setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, text.dp)
}

/** The text of the one-line widget: the [name] or the [temps] (the other one hidden); hides the dimmed name. */
internal fun RemoteViews.rowText(name: FittedText?, temps: FittedText?) {
    setViewVisibility(R.id.row_name, View.GONE)
    fitted(R.id.title, name, hidden = View.GONE)
    fitted(R.id.temps, temps, hidden = View.GONE)
    if (temps == null)
        setContentDescription(R.id.temps, null)
}

/** The button of the one-line widget: [icon], [label] next to it when [showLabel], [description] for screen readers. */
internal fun RemoteViews.rowButton(
    icon: Int,
    label: String,
    description: String,
    colors: ButtonColors,
    onClick: PendingIntent,
    showLabel: Boolean,
    fontScale: Float,
) {
    setViewVisibility(R.id.row_button, View.VISIBLE)
    setTextViewTextSize(R.id.row_button_text, TypedValue.COMPLEX_UNIT_DIP, rowLabelDp(fontScale))
    setImageViewResource(R.id.row_button_icon, icon)
    setColorStateList(R.id.row_button_icon, "setImageTintList", ColorStateList.valueOf(colors.content))
    setTextViewText(R.id.row_button_text, label)
    setTextColor(R.id.row_button_text, colors.content)
    setViewVisibility(R.id.row_button_text, if (showLabel) View.VISIBLE else View.GONE)
    setContentDescription(R.id.row_button, description)
    tint(R.id.row_button, colors.background)
    setOnClickPendingIntent(R.id.row_button, onClick)
}

/**
 * Dot color of a bound widget: green connected, amber connecting, red failed (retrying), grey otherwise. Show it with
 * [visibleOn], the background is the user's choice.
 */
internal fun statusColor(link: WidgetLink): Int = when (link) {
    WidgetLink.Connected -> 0xFF4CAF50.toInt()
    WidgetLink.Connecting -> 0xFFFFB300.toInt()
    WidgetLink.FailedRetrying -> 0xFFE53935.toInt()
    WidgetLink.NotConnected -> 0xFF8A817C.toInt()
}
