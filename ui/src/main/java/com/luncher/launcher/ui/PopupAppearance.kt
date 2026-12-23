package com.luncher.launcher.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.TextView
import com.luncher.domain.appearance.ClockFont
import com.luncher.domain.appearance.ClockWeight
import com.luncher.domain.appearance.ColorRoles
import kotlin.math.roundToInt

/** The shared appearance of all Luncher menus and dialogs, independent from tile geometry. */
object PopupAppearance {
    data class Values(
        val color: Int = 0xff202124.toInt(),
        val opacity: Int = 95,
        val font: ClockFont = ClockFont.SANS,
        val weight: ClockWeight = ClockWeight.REGULAR,
        val radius: Int = 16,
        val rowSpacingDp: Int = 0,
        val textScalePercent: Int = 100,
    ) {
        val background: Int get() = Color.argb((opacity * 255f / 100).roundToInt(),
            Color.red(color), Color.green(color), Color.blue(color))
        val foreground: Int get() = if (opacity >= 65 && (Color.red(color) * .299f +
            Color.green(color) * .587f + Color.blue(color) * .114f) > 155f) Color.BLACK else Color.WHITE
        /** A subtle tone of this menu itself, never a color from the unrelated home palette. */
        val raisedSurface: Int get() {
            val hsv = FloatArray(3)
            Color.colorToHSV(color, hsv)
            hsv[2] = (hsv[2] + if (hsv[2] < .72f) .10f else -.10f).coerceIn(0f, 1f)
            return Color.HSVToColor(Color.alpha(background), hsv)
        }
        fun corner(context: Context): Float = radius * context.resources.displayMetrics.density
        fun roles(base: ColorRoles): ColorRoles {
            val focus = AdaptiveTheme.focusColor(color)
            val focusedText = focus?.let { com.luncher.domain.appearance.adaptiveForeground(it) } ?: base.inverseOnSurface
            return base.copy(surface = background, surfaceHigh = raisedSurface, onSurface = foreground, onSurfaceVariant = foreground,
                inverseSurface = focus ?: base.inverseSurface,
                inverseSurfacePressed = focus?.let {
                    val pressed = com.luncher.domain.appearance.mixThemeColor(it, focusedText, .10f)
                    if (com.luncher.domain.appearance.adaptiveContrast(pressed,focusedText) >= 4.5) pressed else it
                } ?: base.inverseSurfacePressed,
                inverseOnSurface = focusedText)
        }
    }

    // Reuse the existing app-list preferences: the user's chosen appearance becomes the shared one.
    private fun prefs(context: Context) = context.getSharedPreferences("folder_popup", Context.MODE_PRIVATE)

    fun read(context: Context): Values = readStored(context).let { it.copy(color = AdaptiveTheme.menuColor(it.color)) }

    fun readStored(context: Context): Values {
        val p = prefs(context)
        return Values(p.getInt("color", 0xff202124.toInt()),
            p.getInt("opacity", 95).coerceIn(0, 100),
            ClockFont.entries.firstOrNull { it.name == p.getString("font", null) } ?: ClockFont.SANS,
            ClockWeight.entries.firstOrNull { it.name == p.getString("weight", null) } ?: ClockWeight.REGULAR,
            p.getInt("radius", 16).coerceIn(0, 56),
            p.getInt("rowSpacingDp", 0).coerceIn(-16, 16),
            p.getInt("textScalePercent", 100).coerceIn(80, 130))
    }
    fun save(context: Context, values: Values) {
        prefs(context).edit().putInt("color", values.color).putInt("opacity", values.opacity)
            .putString("font", values.font.name).putString("weight", values.weight.name)
            .putInt("radius", values.radius)
            .putInt("rowSpacingDp", values.rowSpacingDp.coerceIn(-16, 16))
            .putInt("textScalePercent", values.textScalePercent.coerceIn(80, 130)).apply()
    }

    // Main-thread weak maps preserve each view's original XML dimensions through repeat styling,
    // without keeping rejected/recycled menus alive or compounding text size.
    private data class RowBase(val height: Int, val start: Int, val top: Int, val end: Int, val bottom: Int)
    private val rowBases = java.util.WeakHashMap<View, RowBase>()
    private val rowStyles = java.util.WeakHashMap<View, Values>()
    private val textSizes = java.util.WeakHashMap<TextView, Float>()

    fun applyRowSpacing(view: View, style: Values): Boolean {
        val base = rowBases.getOrPut(view) { RowBase(view.minimumHeight, view.paddingStart, view.paddingTop, view.paddingEnd, view.paddingBottom) }
        val previous = rowStyles.put(view, style)
        val changed = previous != style
        val extra = (style.rowSpacingDp * view.resources.displayMetrics.density).roundToInt()
        val height = (base.height + extra).coerceAtLeast(0)
        val top = (base.top + extra / 2).coerceAtLeast(0)
        val bottom = (base.bottom + extra - extra / 2).coerceAtLeast(0)
        if (view.minimumHeight != height) view.minimumHeight = height
        if (view.paddingTop != top || view.paddingBottom != bottom) view.setPaddingRelative(base.start, top, base.end, bottom)
        return changed && (previous != null || style.rowSpacingDp != 0 || style.textScalePercent != 100 ||
            style.font != ClockFont.SANS || style.weight != ClockWeight.REGULAR)
    }

    private data class SeekTints(val progress: android.content.res.ColorStateList?, val thumb: android.content.res.ColorStateList?)
    private val seekTints = java.util.WeakHashMap<android.widget.SeekBar, SeekTints>()
    private val buttonTints = java.util.WeakHashMap<android.widget.CompoundButton, android.content.res.ColorStateList?>()

    fun applyFonts(view: View, style: Values) {
        val accent = AdaptiveTheme.color()
        if (view is android.widget.SeekBar) {
            if (accent != null) {
                seekTints.getOrPut(view) { SeekTints(view.progressTintList,view.thumbTintList) }
                val tint = android.content.res.ColorStateList.valueOf(accent)
                view.progressTintList = tint; view.thumbTintList = tint
            } else seekTints.remove(view)?.let { view.progressTintList=it.progress; view.thumbTintList=it.thumb }
        }
        if (view is android.widget.CompoundButton) {
            if (accent != null) {
                if (!buttonTints.containsKey(view)) buttonTints[view]=view.buttonTintList
                view.buttonTintList = android.content.res.ColorStateList.valueOf(accent)
            } else if (buttonTints.containsKey(view)) view.buttonTintList=buttonTints.remove(view)
        }
        if (view is TextView) {
            val base = textSizes.getOrPut(view) { view.textSize }
            val size = base * style.textScalePercent.coerceIn(80, 130) / 100f
            if (kotlin.math.abs(view.textSize - size) > 0.01f) view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
            val face = clockTypeface(style.font, style.weight)
            if (view.typeface != face) view.typeface = face
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) applyFonts(view.getChildAt(i), style)
    }
}

/** Applies the shared style to Android alert dialogs without altering their actions or D-pad navigation. */
fun AlertDialog.applyPopupAppearance() {
    val style = PopupAppearance.read(context)
    window?.setBackgroundDrawable(roundRect(style.background, style.corner(context)))
    val adaptiveFocus = AdaptiveTheme.focusColor(style.color)
    val highlight = adaptiveFocus ?: if (style.foreground == Color.WHITE) Color.WHITE else Color.BLACK
    val selected = if (adaptiveFocus == null) { if (style.foreground == Color.WHITE) Color.BLACK else Color.WHITE }
        else com.luncher.domain.appearance.adaptiveForeground(highlight)
    fun paint(view: View) {
        if (view is TextView) {
            PopupAppearance.applyFonts(view, style)
            view.setTextColor(stateColors(style.foreground, selected))
            if (view is android.widget.EditText) view.setHintTextColor(style.foreground)
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) paint(view.getChildAt(i))
    }
    window?.decorView?.let(::paint)
    for (which in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
        getButton(which)?.let { button ->
            val start = button.paddingStart
            val top = button.paddingTop
            val end = button.paddingEnd
            val bottom = button.paddingBottom
            button.background = stateBackground(roundRect(highlight, style.corner(context)), null, null)
            button.setPaddingRelative(start, top, end, bottom)
        }
    }
    listView?.let { list ->
        list.setBackgroundColor(Color.TRANSPARENT)
        list.selector = stateBackground(roundRect(highlight, style.corner(context)), null, null)
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, state: Int) = Unit
            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {
                for (i in 0 until list.childCount) {
                    val row = list.getChildAt(i)
                    PopupAppearance.applyRowSpacing(row, style)
                    paint(row)
                    if (row is ViewGroup) for (j in 0 until row.childCount)
                        row.getChildAt(j).isDuplicateParentStateEnabled = true
                }
            }
        })
    }
}

/** All native AlertDialogs use the same appearance, including dialogs created before show(). */
class LuncherAlertDialogBuilder(context: Context) : AlertDialog.Builder(context) {
    override fun create(): AlertDialog = super.create().also { dialog ->
        dialog.setOnShowListener { dialog.applyPopupAppearance() }
    }
    override fun show(): AlertDialog = create().also { it.show() }
}
