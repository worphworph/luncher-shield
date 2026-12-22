package com.luncher.launcher.home

import android.content.Context
import android.util.AttributeSet
import android.view.FocusFinder
import android.view.View
import android.widget.LinearLayout
import android.widget.ImageView
import android.graphics.Bitmap
import com.luncher.domain.appearance.Side
import com.luncher.domain.appearance.TopBarAppearance
import com.luncher.domain.layout.TopBarItem
import com.luncher.domain.layout.topBarLayout

/**
 * The home screen's top bar: the clock and the settings entry, each at the edge of the bar that
 * the domain's [topBarLayout] gives for the home screen's [appearance], and the time on its side of
 * the date, each of the two only if it shows. The move mode's title and key hint stay between them,
 * in the order the layout file gives, since they replace both.
 *
 * Left and Right move the focus only among the bar's own items, in the order the layout gives
 * them, and do nothing at its ends; Up and Down are Android's search, Down to the tiles.
 */
internal class TopBarView(context: Context, attrs: AttributeSet?) : LinearLayout(context, attrs) {

    private lateinit var clock: ClockView
    private lateinit var settings: View
    private lateinit var logo: ImageView
    private var logoWidth = 0
    private var logoHeight = 0
    private val gap get() = resources.getDimensionPixelSize(R.dimen.home_clock_gap)
    private val centeredLogo get() = logo.visibility == View.VISIBLE && appearance.logoSide == Side.CENTER

    /** From the home screen's appearance; a different one moves the items, compared with `==`. */
    var appearance: TopBarAppearance = TopBarAppearance()
        set(value) {
            if (field == value) return
            field = value
            arrange()
        }

    override fun onFinishInflate() {
        super.onFinishInflate()
        clock = findViewById(R.id.home_clock)
        settings = findViewById(R.id.home_actions)
        logo = findViewById(R.id.home_logo)
        arrange()
    }

    private fun arrange() {
        val layout = topBarLayout(appearance)
        val settingsAtLeft = TopBarItem.SETTINGS in layout.left
        val size = resources.getDimensionPixelSize(R.dimen.home_settings_size) * appearance.iconScale / 100
        val padding = resources.getDimensionPixelSize(R.dimen.home_settings_padding) * appearance.iconScale / 100
        for (id in intArrayOf(R.id.home_settings, R.id.home_vpn)) {
            findViewById<View>(id).apply {
                layoutParams = layoutParams.apply { width = size; height = size }
                setPadding(padding, padding, padding, padding)
            }
        }
        findViewById<View>(R.id.home_move_title).minimumHeight = size
        // The clock fills the rest of the bar, even with nothing in it, so the gear stays at its edge.
        clock.arrange(if (layout.center.isNotEmpty()) layout.center else if (settingsAtLeft) layout.right else layout.left, atRight = settingsAtLeft, centered = layout.center.isNotEmpty(), appearance = appearance)
        move(if (settingsAtLeft) settings else clock, 0)
        move(if (settingsAtLeft) clock else settings, childCount - 1)
        move(logo, if (appearance.logoSide == Side.RIGHT) childCount - 1 else 0)
        requestLayout()
        invalidate()
    }

    fun showLogo(bitmap: Bitmap?, width: Int = 0, height: Int = 0) {
        logoWidth = width
        logoHeight = height
        logo.setImageBitmap(bitmap)
        logo.layoutParams = logo.layoutParams.apply { this.width = width; this.height = height }
        restoreLogo()
    }

    fun restoreLogo() {
        logo.visibility = if (logo.drawable != null) View.VISIBLE else View.GONE
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (!::clock.isInitialized) return
        val settingsAtLeft = TopBarItem.SETTINGS in topBarLayout(appearance).left
        val logoSpace = if (logo.visibility == View.VISIBLE && !centeredLogo) logo.measuredWidth else 0
        val left = (if (settingsAtLeft) settings.measuredWidth else 0) + if (appearance.logoSide == Side.LEFT) logoSpace else 0
        val right = (if (settingsAtLeft) 0 else settings.measuredWidth) + if (appearance.logoSide == Side.RIGHT) logoSpace else 0
        clock.centerOffset = (right - left) / 2
        if (centeredLogo && clock.visibility == View.VISIBLE) {
            val available = (measuredWidth - paddingLeft - paddingRight - settings.measuredWidth).coerceAtLeast(0)
            clock.measure(MeasureSpec.makeMeasureSpec(available, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(measuredWidth, paddingTop + logoHeight + gap + maxOf(clock.measuredHeight, settings.measuredHeight) + paddingBottom)
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (!centeredLogo || clock.visibility != View.VISIBLE) {
            super.onLayout(changed, l, t, r, b)
            return
        }
        val x = (width - logoWidth) / 2
        logo.layout(x, paddingTop, x + logoWidth, paddingTop + logoHeight)
        val y = paddingTop + logoHeight + gap
        val rowHeight = maxOf(clock.measuredHeight, settings.measuredHeight)
        fun place(view: View, left: Int) {
            val top = y + (rowHeight - view.measuredHeight) / 2
            view.layout(left, top, left + view.measuredWidth, top + view.measuredHeight)
        }
        val settingsAtLeft = TopBarItem.SETTINGS in topBarLayout(appearance).left
        place(settings, if (settingsAtLeft) paddingLeft else width - paddingRight - settings.measuredWidth)
        place(clock, if (settingsAtLeft) paddingLeft + settings.measuredWidth else paddingLeft)
    }

    // Android's own search would go on to the nearest tile that way, below the bar: from the
    // settings entry at the right, the one a pixel left of its right edge on a 1080p TV.
    override fun focusSearch(focused: View, direction: Int): View? {
        if (direction != FOCUS_LEFT && direction != FOCUS_RIGHT) return super.focusSearch(focused, direction)
        return FocusFinder.getInstance().findNextFocus(this, focused, direction) ?: focused
    }

    /** Moves [view] to [index] among the bar's children. Detached, not removed: removing would take the focus away from it. */
    private fun move(view: View, index: Int) {
        val from = indexOfChild(view)
        if (from == index) return
        detachViewFromParent(from)
        attachViewToParent(view, index, view.layoutParams)
    }
}
