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
    const val MIN_ROW_SPACING_DP = -24
    const val MAX_ROW_SPACING_DP = 16
    const val MIN_ROW_HEIGHT_DP = 32
    const val DEFAULT_MENU_TEXT_SP = 18
    const val MIN_MENU_TEXT_SP = 8
    const val MAX_MENU_TEXT_SP = 32
    private const val DEFAULT_NATIVE_ROW_HEIGHT_DP = 56
    const val MIN_MENU_ROW_HEIGHT_DP = 18
    const val MAX_MENU_ROW_HEIGHT_DP = 80
    data class Values(
        val color: Int = 0xff202124.toInt(),
        val opacity: Int = 95,
        val font: ClockFont = ClockFont.SANS,
        val weight: ClockWeight = ClockWeight.REGULAR,
        val radius: Int = 16,
        val rowSpacingDp: Int = 0,
        // Retain the old value until an explicit menu size is selected.
        val textScalePercent: Int = 100,
        val menuTextSizeSp: Int? = null,
        val menuRowHeightDp: Int? = null,
    ) {
        val displayedMenuRowHeightDp: Int get() = (menuRowHeightDp ?: (DEFAULT_NATIVE_ROW_HEIGHT_DP + rowSpacingDp))
            .coerceIn(MIN_MENU_ROW_HEIGHT_DP,MAX_MENU_ROW_HEIGHT_DP)
        val displayedMenuTextSp: Int get() = (menuTextSizeSp ?: (DEFAULT_MENU_TEXT_SP * textScalePercent / 100f).roundToInt())
            .coerceIn(MIN_MENU_TEXT_SP, MAX_MENU_TEXT_SP)
        val effectiveTextScale: Float get() = menuTextSizeSp?.coerceIn(MIN_MENU_TEXT_SP,MAX_MENU_TEXT_SP)
            ?.let { it.toFloat() / DEFAULT_MENU_TEXT_SP } ?: (textScalePercent.coerceIn(80,130) / 100f)
        val background: Int get() = Color.argb((opacity * 255f / 100).roundToInt(),
            Color.red(color), Color.green(color), Color.blue(color))
        val foreground: Int get() = if (opacity >= 65) com.luncher.domain.appearance.adaptiveForeground(color) else Color.WHITE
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
            val focusedText = com.luncher.domain.appearance.adaptiveForeground(focus ?: base.inverseSurface)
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

    /** The user's configured surface is fixed; only the focus/accent adapts to artwork. */
    fun read(context: Context): Values = readStored(context)

    fun readStored(context: Context): Values {
        val p = prefs(context)
        return Values(p.getInt("color", 0xff202124.toInt()),
            p.getInt("opacity", 95).coerceIn(0, 100),
            ClockFont.entries.firstOrNull { it.name == p.getString("font", null) } ?: ClockFont.SANS,
            ClockWeight.entries.firstOrNull { it.name == p.getString("weight", null) } ?: ClockWeight.REGULAR,
            p.getInt("radius", 16).coerceIn(0, 56),
            p.getInt("rowSpacingDp", 0).coerceIn(MIN_ROW_SPACING_DP, MAX_ROW_SPACING_DP),
            p.getInt("textScalePercent", 100).coerceIn(80, 130),
            if(p.contains("menuTextSizeSp")) p.getInt("menuTextSizeSp",DEFAULT_MENU_TEXT_SP).coerceIn(MIN_MENU_TEXT_SP,MAX_MENU_TEXT_SP) else null,
            if(p.contains("menuRowHeightDp")) p.getInt("menuRowHeightDp",DEFAULT_NATIVE_ROW_HEIGHT_DP).coerceIn(MIN_MENU_ROW_HEIGHT_DP,MAX_MENU_ROW_HEIGHT_DP) else null)
    }
    fun save(context: Context, values: Values) {
        val editor = prefs(context).edit().putInt("color", values.color).putInt("opacity", values.opacity)
            .putString("font", values.font.name).putString("weight", values.weight.name)
            .putInt("radius", values.radius)
            .putInt("rowSpacingDp", values.rowSpacingDp.coerceIn(MIN_ROW_SPACING_DP, MAX_ROW_SPACING_DP))
            .putInt("textScalePercent", values.textScalePercent.coerceIn(80, 130))
        if(values.menuTextSizeSp==null) editor.remove("menuTextSizeSp")
        else editor.putInt("menuTextSizeSp",values.displayedMenuTextSp)
        if(values.menuRowHeightDp==null) editor.remove("menuRowHeightDp")
        else editor.putInt("menuRowHeightDp",values.displayedMenuRowHeightDp)
        editor.apply()
    }

    // Main-thread weak maps preserve each view's original XML dimensions through repeat styling,
    // without keeping rejected/recycled menus alive or compounding text size.
    private data class RowBase(val height: Int, val start: Int, val top: Int, val end: Int, val bottom: Int, val textHeight: Int?)
    private val rowBases = java.util.WeakHashMap<View, RowBase>()
    private val rowStyles = java.util.WeakHashMap<View, Values>()
    private val textSizes = java.util.WeakHashMap<TextView, Float>()
    private val iconSizes = java.util.WeakHashMap<ThemedIcon, Pair<Int,Int>>()

    fun applyRowSpacing(view: View, style: Values, nativeListRow: Boolean = false): Boolean {
        val text = view as? TextView
        val base = rowBases.getOrPut(view) { RowBase(view.minimumHeight, view.paddingStart, view.paddingTop, view.paddingEnd, view.paddingBottom, text?.minHeight?.takeIf { it >= 0 }) }
        val previous = rowStyles.put(view, style)
        val changed = previous != style
        val density = view.resources.displayMetrics.density
        val target = style.menuRowHeightDp?.let { (style.displayedMenuRowHeightDp*density).roundToInt() }
        val reference = if(nativeListRow) maxOf(base.height,base.textHeight ?: 0,(DEFAULT_NATIVE_ROW_HEIGHT_DP*density).roundToInt()) else base.height
        val extra = target?.minus(reference) ?: (style.rowSpacingDp * density).roundToInt()
        // Android AlertDialog uses TextView/CheckedTextView rows with an independent TextView
        // minimum height. A View-only minimum cannot shrink those native rows. Match Luncher's
        // usual menu pitch (56dp at zero, 40dp at -16, 32dp at -24), preserving a larger original minimum
        // if the native theme requires it, and never alter a line-based text minimum.
        val nativeHeight = if (target!=null && nativeListRow && text!=null && base.textHeight!=null) target
        else if (nativeListRow && text != null && base.textHeight != null) {
            (maxOf(base.height, base.textHeight, (DEFAULT_NATIVE_ROW_HEIGHT_DP * density).roundToInt()) + extra)
                .coerceAtLeast((MIN_ROW_HEIGHT_DP * density).roundToInt())
        } else null
        val height = target ?: nativeHeight ?: (base.height + extra).coerceAtLeast(minOf(base.height, (MIN_ROW_HEIGHT_DP * density).roundToInt()))
        if (nativeHeight != null && text != null && text.minHeight != nativeHeight) text.minHeight = nativeHeight
        val top = (base.top + extra / 2).coerceAtLeast(0)
        val bottom = (base.bottom + extra - extra / 2).coerceAtLeast(0)
        if (view.minimumHeight != height) view.minimumHeight = height
        if (view.paddingTop != top || view.paddingBottom != bottom) view.setPaddingRelative(base.start, top, base.end, bottom)
        // Only menu glyphs (not artwork or previews) become smaller when the user chooses a compact height.
        if(view is ListEntry) for(i in 0 until view.childCount) {
            val icon=view.getChildAt(i) as? ThemedIcon ?: continue
            val params=icon.layoutParams ?: continue
            val original=iconSizes.getOrPut(icon) { params.width to params.height }
            if(original.first<=0 || original.second<=0) continue
            val cap=target?.let { (it-top-bottom).coerceAtLeast((12*density).roundToInt()) }
            val w=cap?.let { minOf(original.first,it) } ?: original.first
            val h=cap?.let { minOf(original.second,it) } ?: original.second
            if(params.width!=w || params.height!=h) { params.width=w; params.height=h; icon.layoutParams=params }
        }
        return changed && (previous != null || style.rowSpacingDp != 0 || style.menuRowHeightDp != null || style.effectiveTextScale != 1f ||
            style.font != ClockFont.SANS || style.weight != ClockWeight.REGULAR)
    }

    private data class SeekTints(val progress: android.content.res.ColorStateList?, val thumb: android.content.res.ColorStateList?)
    private val seekTints = java.util.WeakHashMap<android.widget.SeekBar, SeekTints>()
    private val buttonTints = java.util.WeakHashMap<android.widget.CompoundButton, android.content.res.ColorStateList?>()

    /** A text input retains its own surface when focused; unlike a menu row it never inverts. */
    fun styleInput(view: android.widget.EditText, foreground: Int) {
        view.setTextColor(foreground)
        view.setHintTextColor(foreground)
        view.highlightColor = withAlpha(foreground, .30f)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            view.textCursorDrawable = view.textCursorDrawable?.mutate()?.apply { setTint(foreground) }
        }
    }

    fun applyFonts(view: View, style: Values, nativeMenuRow: Boolean = false) {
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
            val size = if(nativeMenuRow && style.menuTextSizeSp!=null) android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP,style.displayedMenuTextSp.toFloat(),view.resources.displayMetrics)
                else base * style.effectiveTextScale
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
    val rowColors = stateColors(style.foreground, selected)
    fun paint(view: View, nativeRow: Boolean = false, customEntry: Boolean = false) {
        // A custom ListEntry already has a real focus surface and matching role colors.
        // Keep its own colors; only native list rows and action buttons use this selector.
        val entry = customEntry || view is ListEntry
        if (view is TextView) {
            PopupAppearance.applyFonts(view, style, nativeMenuRow = nativeRow && !entry)
            when {
                view is android.widget.EditText -> PopupAppearance.styleInput(view, style.foreground)
                entry || view is PillButton -> Unit
                nativeRow -> {
                    view.setTextColor(rowColors)
                    if (view is android.widget.CheckedTextView) view.checkMarkTintList = rowColors
                }
                else -> view.setTextColor(style.foreground)
            }
        }
        // Lists paint their visible/recycled rows separately. Do not accidentally style them as
        // ordinary text while walking the dialog title, message, labels and input controls.
        if (view is ViewGroup && view !is AbsListView) for (i in 0 until view.childCount) {
            val child = view.getChildAt(i)
            if (nativeRow) child.isDuplicateParentStateEnabled = true
            paint(child, nativeRow, entry)
        }
    }
    window?.decorView?.let { paint(it) }
    for (which in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
        getButton(which)?.let { button ->
            val start = button.paddingStart
            val top = button.paddingTop
            val end = button.paddingEnd
            val bottom = button.paddingBottom
            button.background = stateBackground(roundRect(highlight, style.corner(context)), null, null)
            button.setTextColor(rowColors)
            button.setPaddingRelative(start, top, end, bottom)
        }
    }
    listView?.let { list ->
        list.setBackgroundColor(Color.TRANSPARENT)
        list.selector = stateBackground(roundRect(highlight, style.corner(context)), null, null)
        fun styleRows() {
            for (i in 0 until list.childCount) {
                val row = list.getChildAt(i)
                PopupAppearance.applyRowSpacing(row, style, nativeListRow = row is TextView)
                paint(row, nativeRow = true)
                if (row is ViewGroup) for (j in 0 until row.childCount)
                    row.getChildAt(j).isDuplicateParentStateEnabled = true
            }
        }
        // OnShow may happen after the first rows are attached, or before a first layout. Cover
        // both and recycled rows, without replacing the adapter, listeners or checked state.
        styleRows()
        list.post { styleRows() }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, state: Int) = Unit
            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) = styleRows()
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
