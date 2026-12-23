package com.luncher.launcher.ui

import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.Window
import com.luncher.domain.appearance.ColorRoles

/**
 * A floating panel's window (a settings panel, a dialog, a menu): the theme's panel color, with
 * rounded corners of [corner] px (a panel's, `corner_panel`, unless a tile's menu follows the
 * tiles'), which its shadow follows; and everything in it styled ([styleAll]).
 */
@Suppress("UNUSED_PARAMETER") // Legacy callers may pass a radius; the shared menu setting always wins.
fun Window.stylePanel(roles: ColorRoles, corner: Float = PopupAppearance.read(context).corner(context)) {
    val popup = PopupAppearance.read(context)
    setBackgroundDrawable(roundRect(popup.background, popup.corner(context)))
    decorView.styleAll(popup.roles(roles))
    PopupAppearance.applyFonts(decorView, popup)
}

/**
 * A floating panel that's a view in a window covering the screen (the settings panel, the window
 * after a share), the window drawing the dim: the theme's panel color with a panel's rounded
 * corners, which its shadow follows, and everything in it styled. A window of its own would leave
 * the dim to Android, which doesn't fade it with the window ([ScreenDim]).
 */
fun View.stylePanel(roles: ColorRoles) {
    val popup = PopupAppearance.read(context)
    background = roundRect(popup.background, popup.corner(context))
    styleAll(popup.roles(roles))
    PopupAppearance.applyFonts(this, popup)
}

/** No wider than the screen leaves beside a dialog's margins, on a small or low-density one. */
fun View.fitPanelToScreen() {
    val margin = context.resources.getDimensionPixelSize(R.dimen.dialog_margin)
    layoutParams.width = minOf(
        context.resources.getDimensionPixelSize(R.dimen.dialog_width),
        context.resources.displayMetrics.widthPixels - 2 * margin,
    )
}

/** A screen's own window (an editor, Add from folder): the theme's screen color behind it, and everything in it styled. */
fun Window.styleScreen(roles: ColorRoles) {
    setBackgroundDrawable(ColorDrawable(roles.screen))
    decorView.styleAll(roles)
    PopupAppearance.applyFonts(decorView, PopupAppearance.read(context))
    fun stylePlainLabels(view: View) {
        // Programmatic editor labels are plain TextViews, not ThemedText. They sit on the
        // actual full-screen surface, so do not inherit the platform's possibly inverse theme.
        if (view.javaClass == android.widget.TextView::class.java && view.background == null) {
            (view as android.widget.TextView).setTextColor(com.luncher.domain.appearance.adaptiveForeground(roles.screen))
        }
        if (view is android.view.ViewGroup) for (i in 0 until view.childCount) stylePlainLabels(view.getChildAt(i))
    }
    stylePlainLabels(decorView)
}
