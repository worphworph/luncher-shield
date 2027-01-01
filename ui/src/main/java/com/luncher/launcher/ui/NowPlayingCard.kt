package com.luncher.launcher.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** A single D-pad target; no timers, artwork fetching, or animations. */
class NowPlayingCard(context: Context) : LinearLayout(context) {
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private val cover = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    private val titleView = TextView(context).apply { setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false }
    private val artistView = TextView(context).apply { setTextColor(0xffdddddd.toInt()); isSingleLine = true; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false }
    private val glyph = TextView(context).apply { setTextColor(Color.WHITE); gravity = Gravity.CENTER; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    private var accent = 0xfffb8c54.toInt()
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        isFocusable = false
        addView(cover, LayoutParams(dp(34), dp(34)))
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(titleView)
            addView(artistView)
        }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = dp(6) })
        addView(glyph, LayoutParams(dp(25), LayoutParams.MATCH_PARENT))
        scale(100)
        refreshBackground()
        setOnFocusChangeListener { _, _ -> refreshBackground() }
    }
    fun scale(percent: Int) {
        val f = percent.coerceIn(75,150) / 100f
        cover.layoutParams = cover.layoutParams.apply { width = (dp(34)*f).toInt(); height = width }
        glyph.layoutParams = glyph.layoutParams.apply { width = (dp(25)*f).toInt() }
        titleView.textSize = 13f*f
        artistView.textSize = 11f*f
        glyph.textSize = 17f*f
        val padding = (dp(4)*f).toInt()
        setPadding(padding,padding,padding,padding)
    }
    fun theme(color: Int) { if (accent != color) { accent = color; refreshBackground() } }
    private fun refreshBackground() {
        background = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(if (hasFocus()) 0xff303030.toInt() else 0xc0202020.toInt())
            if (hasFocus()) setStroke(dp(2).coerceAtLeast(1), accent)
        }
    }
    fun show(title: String, artist: String, bitmap: Bitmap?, playing: Boolean, canToggle: Boolean) {
        if (titleView.text.toString()!=title) titleView.text=title
        if (artistView.text.toString()!=artist) artistView.text=artist
        artistView.visibility = if (artist.isEmpty()) View.GONE else View.VISIBLE
        cover.setImageBitmap(bitmap)
        cover.visibility = if (bitmap == null) View.GONE else View.VISIBLE
        glyph.text = if (!canToggle) "" else if (playing) "Ⅱ" else "▶"
        glyph.visibility = if (canToggle) View.VISIBLE else View.GONE
        contentDescription = listOf(title,artist, if (canToggle) (if (playing) "⏸" else "▶") else "").filter { it.isNotEmpty() }.joinToString(", ")
        isFocusable = canToggle
        isClickable = canToggle
    }
    fun clear() { cover.setImageDrawable(null); titleView.text=""; artistView.text=""; isFocusable=false; isClickable=false }
}
