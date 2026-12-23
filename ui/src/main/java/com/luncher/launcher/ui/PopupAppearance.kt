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
    ) {
        val background: Int get() = Color.argb((opacity * 255f / 100).roundToInt(),
            Color.red(color), Color.green(color), Color.blue(color))
        val foreground: Int get() = if (opacity >= 65 && (Color.red(color) * .299f +
            Color.green(color) * .587f + Color.blue(color) * .114f) > 155f) Color.BLACK else Color.WHITE
        fun corner(context: Context): Float = radius * context.resources.displayMetrics.density
        fun roles(base: ColorRoles): ColorRoles = base.copy(surface = background,
            onSurface = foreground, onSurfaceVariant = foreground)
    }

    // Reuse the existing app-list preferences: the user's chosen appearance becomes the shared one.
    private fun prefs(context: Context) = context.getSharedPreferences("folder_popup", Context.MODE_PRIVATE)

    fun read(context: Context): Values {
        val p = prefs(context)
        return Values(p.getInt("color", 0xff202124.toInt()),
            p.getInt("opacity", 95).coerceIn(0, 100),
            ClockFont.entries.firstOrNull { it.name == p.getString("font", null) } ?: ClockFont.SANS,
            ClockWeight.entries.firstOrNull { it.name == p.getString("weight", null) } ?: ClockWeight.REGULAR,
            p.getInt("radius", 16).coerceIn(0, 56))
    }
    fun save(context: Context, values: Values) {
        prefs(context).edit().putInt("color", values.color).putInt("opacity", values.opacity)
            .putString("font", values.font.name).putString("weight", values.weight.name)
            .putInt("radius", values.radius).apply()
    }

    fun applyFonts(view: View, style: Values) {
        if (view is TextView) view.typeface = clockTypeface(style.font, style.weight)
        if (view is ViewGroup) for (i in 0 until view.childCount) applyFonts(view.getChildAt(i), style)
    }
}

/** Applies the shared style to Android alert dialogs without altering their actions or D-pad navigation. */
fun AlertDialog.applyPopupAppearance() {
    val style = PopupAppearance.read(context)
    window?.setBackgroundDrawable(roundRect(style.background, style.corner(context)))
    val selected = if (style.foreground == Color.WHITE) Color.BLACK else Color.WHITE
    val highlight = if (style.foreground == Color.WHITE) Color.WHITE else Color.BLACK
    val face = clockTypeface(style.font, style.weight)
    fun paint(view: View) {
        if (view is TextView) {
            view.typeface = face
            view.setTextColor(stateColors(style.foreground, selected))
            if (view is android.widget.EditText) view.setHintTextColor(style.foreground)
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) paint(view.getChildAt(i))
    }
    window?.decorView?.let(::paint)
    listView?.let { list ->
        list.setBackgroundColor(Color.TRANSPARENT)
        list.selector = stateBackground(roundRect(highlight, style.corner(context).coerceAtMost(12f * context.resources.displayMetrics.density)), null, null)
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, state: Int) = Unit
            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {
                for (i in 0 until list.childCount) {
                    val row = list.getChildAt(i)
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
