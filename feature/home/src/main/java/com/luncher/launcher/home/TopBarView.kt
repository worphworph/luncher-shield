package com.luncher.launcher.home

import android.content.Context
import android.util.AttributeSet
import android.view.FocusFinder
import android.view.View
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.FrameLayout
import com.luncher.launcher.ui.NowPlayingCard
import com.luncher.domain.appearance.nowPlayingSlot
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
    private lateinit var media: FrameLayout
    private lateinit var card: NowPlayingCard
    private var track: PlayingTrack? = null
    private var mediaAvailable = false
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
        media = FrameLayout(context).apply { visibility = View.GONE; isFocusable = false }
        card = NowPlayingCard(context)
        media.addView(card, FrameLayout.LayoutParams(0, 0))
        addView(media, LayoutParams(0, 0))
        arrange()
    }

    private fun arrange() {
        val layout = topBarLayout(appearance)
        val settingsAtLeft = TopBarItem.SETTINGS in layout.left
        val size = resources.getDimensionPixelSize(R.dimen.home_settings_size) * appearance.iconScale / 100
        val padding = resources.getDimensionPixelSize(R.dimen.home_settings_padding) * appearance.iconScale / 100
        for (id in intArrayOf(R.id.home_notifications, R.id.home_settings, R.id.home_vpn)) {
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
        // Reserve an independent safe slot next to the configured logo; centered logo uses the row below.
        val order = (0 until childCount).map { getChildAt(it) }.filter { it !== media }
        val target = when (appearance.logoSide) {
            Side.LEFT -> order.indexOf(logo)+1
            Side.RIGHT -> order.indexOf(logo)
            else -> if (settingsAtLeft) order.indexOf(clock) else order.indexOf(settings)
        }
        move(media, target.coerceIn(0, childCount-1))
        card.scale(appearance.nowPlaying.scale)
        updateMediaVisibility()
        requestLayout()
        invalidate()
    }

    fun mediaTrack(value: PlayingTrack?) {
        if ((value == null || !value.toggle) && card.hasFocus()) findViewById<View>(R.id.home_settings).requestFocus()
        track = value
        if (value != null) card.show(value.title, value.artist, value.artwork, value.playing, value.toggle)
        else card.clear()
        updateMediaVisibility()
    }
    fun mediaClick(action: () -> Unit) { card.setOnClickListener { action() } }
    fun mediaTheme(accent: Int) { card.theme(accent) }
    fun mediaNormalBar(): View = media
    fun restoreMedia() { updateMediaVisibility() }
    private fun updateMediaVisibility() {
        val show = appearance.nowPlaying.enabled && track != null && clock.visibility == View.VISIBLE
        if (!show && card.hasFocus()) findViewById<View>(R.id.home_settings).requestFocus()
        media.visibility = if (show) View.VISIBLE else View.GONE
        requestLayout()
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

    // The clock's visible digits, not the taller combined clock/date block, define the row axis.
    private var clockTop = 0
    private var digitY: Int? = null

    private fun measureDigitRow(includeLogo: Boolean): Int {
        val sideLogoHeight = if (includeLogo && logo.visibility == View.VISIBLE) logo.measuredHeight else 0
        val accessoryHeight = maxOf(settings.measuredHeight, if (mediaAvailable) media.measuredHeight else 0)
        val height = clock.measuredHeight
        val anchor = clock.digitCenter
        digitY = anchor
        if (anchor == null) {
            val row = maxOf(height, accessoryHeight, sideLogoHeight)
            clockTop = (row - height) / 2
            return row
        }
        val digitTop = anchor - clock.digitHeight / 2
        clockTop = maxOf(0, (accessoryHeight + 1) / 2 - anchor, -digitTop)
        return maxOf(clockTop + height, clockTop + anchor + (accessoryHeight + 1) / 2,
            clockTop + digitTop + sideLogoHeight)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!::clock.isInitialized) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        // Side logos keep their configured dimensions; their top, not their size,
        // follows the visible clock digits. The row grows to fit larger logos.
        logo.layoutParams.width = logoWidth
        logo.layoutParams.height = logoHeight
        mediaAvailable = false
        val show = appearance.nowPlaying.enabled && track != null && clock.visibility == View.VISIBLE
        if (show) {
            val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            clock.measure(unspecified, unspecified)
            settings.measure(unspecified, unspecified)
            val gap = (8 * resources.displayMetrics.density).toInt()
            val reservedLogo = if (logo.visibility == View.VISIBLE && !centeredLogo) logoWidth else 0
            val available = MeasureSpec.getSize(widthMeasureSpec)-paddingLeft-paddingRight-settings.measuredWidth-clock.measuredWidth-reservedLogo-gap
            val slot = nowPlayingSlot(available, resources.displayMetrics.density, appearance.nowPlaying)
            if (slot != null) {
                mediaAvailable = true
                media.layoutParams.width = slot.width + gap
                media.layoutParams.height = slot.height
                card.layoutParams = FrameLayout.LayoutParams(slot.contentWidth, slot.height-(16*resources.displayMetrics.density).toInt()).apply {
                    leftMargin = slot.left+gap
                    topMargin = slot.top
                }
            }
        }
        if (!mediaAvailable) {
            media.layoutParams.width = 0
            media.layoutParams.height = 0
        }
        if (!mediaAvailable && card.hasFocus()) findViewById<View>(R.id.home_settings).requestFocus()
        card.visibility = if (mediaAvailable) View.VISIBLE else View.INVISIBLE
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (clock.visibility != View.VISIBLE) return
        val settingsAtLeft = TopBarItem.SETTINGS in topBarLayout(appearance).left
        val logoSpace = if (logo.visibility == View.VISIBLE && !centeredLogo) logo.measuredWidth else 0
        val mediaSpace = if (mediaAvailable) media.measuredWidth else 0
        val left = (if (settingsAtLeft) settings.measuredWidth else 0) + (if (appearance.logoSide == Side.LEFT) logoSpace else 0) + (if (appearance.logoSide == Side.LEFT || (centeredLogo && settingsAtLeft)) mediaSpace else 0)
        val right = (if (settingsAtLeft) 0 else settings.measuredWidth) + (if (appearance.logoSide == Side.RIGHT) logoSpace else 0) + (if (appearance.logoSide == Side.RIGHT || (centeredLogo && !settingsAtLeft)) mediaSpace else 0)
        clock.centerOffset = (right - left) / 2
        if (centeredLogo) {
            val available = (measuredWidth - paddingLeft - paddingRight - settings.measuredWidth - mediaSpace).coerceAtLeast(0)
            clock.measure(MeasureSpec.makeMeasureSpec(available, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        }
        val rowHeight = measureDigitRow(includeLogo = !centeredLogo)
        val logoLine = if (centeredLogo) logoHeight + gap else 0
        setMeasuredDimension(measuredWidth, resolveSize(paddingTop + logoLine + rowHeight + paddingBottom, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (clock.visibility != View.VISIBLE) {
            super.onLayout(changed, l, t, r, b)
            return
        }
        val separateLogo = centeredLogo
        val rowTop = paddingTop + if (separateLogo) logoHeight + gap else 0
        val rowHeight = height - rowTop - paddingBottom
        val anchor = digitY?.let { rowTop + clockTop + it } ?: (rowTop + rowHeight / 2)
        fun place(view: View, left: Int, top: Int) {
            view.layout(left, top, left + view.measuredWidth, top + view.measuredHeight)
        }
        if (!separateLogo) {
            super.onLayout(changed, l, t, r, b)
            place(clock, clock.left, rowTop + clockTop)
            place(settings, settings.left, anchor - settings.measuredHeight / 2)
            if (mediaAvailable) place(media, media.left, anchor - media.measuredHeight / 2)
            if (logo.visibility == View.VISIBLE) {
                val top = if (digitY != null) anchor - clock.digitHeight / 2 else rowTop + (rowHeight - logo.measuredHeight) / 2
                place(logo, logo.left, top)
            }
        } else {
            val x = (width - logoWidth) / 2
            logo.layout(x, paddingTop, x + logoWidth, paddingTop + logoHeight)
            val settingsAtLeft = TopBarItem.SETTINGS in topBarLayout(appearance).left
            place(settings, if (settingsAtLeft) paddingLeft else width - paddingRight - settings.measuredWidth,
                anchor - settings.measuredHeight / 2)
            val mediaWidth = if (mediaAvailable) media.measuredWidth else 0
            if (mediaAvailable) place(media, if (settingsAtLeft) paddingLeft + settings.measuredWidth else width - paddingRight - settings.measuredWidth - mediaWidth,
                anchor - media.measuredHeight / 2)
            place(clock, if (settingsAtLeft) paddingLeft + settings.measuredWidth + mediaWidth else paddingLeft,
                rowTop + clockTop)
        }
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
