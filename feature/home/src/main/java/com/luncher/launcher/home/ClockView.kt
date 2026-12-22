package com.luncher.launcher.home

import android.content.Context
import android.graphics.Rect
import com.luncher.domain.appearance.ClockWeight
import com.luncher.launcher.ui.clockTypeface
import android.text.format.DateFormat
import android.util.AttributeSet
import android.util.TypedValue
import com.luncher.domain.appearance.DatePlacement
import com.luncher.domain.appearance.TopBarAppearance
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.luncher.domain.clock.Clock
import com.luncher.domain.clock.ClockReading
import com.luncher.domain.layout.TopBarItem
import com.luncher.domain.weather.WeatherKind
import com.luncher.launcher.settings.WeatherForecast
import com.luncher.launcher.settings.WeatherLocation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * The time and the date, formatted the way the device's language and hour format setting show
 * them ("14:05  Sunday, 27 September", "2:05 PM  Sunday, September 27"). Its children, the
 * `home_time` and `home_date` text views, come from the layout, which also styles them.
 *
 * The two sit side by side on a shared baseline, in the order and at the side of the view that
 * [arrange] gives, from the top bar's layout, which may leave out either or both. The time always
 * gets its room first: a date too long for what's left ends in "…", on either side. One left out
 * is invisible, not gone: the view stays as tall as with both, so hiding them never moves the
 * tiles below the bar.
 *
 * The screen calls [start] when it becomes visible and [stop] when it's hidden, so a hidden home
 * screen does no work, and the time is read again when it comes back. The screen's lifecycle, not
 * the view's own window visibility: Robolectric never reports that, so the JVM tests couldn't
 * cover it.
 */
internal class ClockView(context: Context, attrs: AttributeSet?) : ViewGroup(context, attrs) {

    private lateinit var time: TextView
    private lateinit var date: TextView
    private lateinit var weather: ClockWeatherView
    private val timeInk = Rect()
    private val weatherController by lazy { HomeWeather(context, ::showWeather) }
    private var weatherWidth = 0
    private val compactGap get() = (gap / 4).coerceAtLeast(1)

    /** Between the time and the date. */
    private val gap = resources.getDimensionPixelSize(R.dimen.home_clock_gap)

    private var timeFirst = true
    private var atRight = false
    private var centered = false
    private var stacked = false
    var centerOffset = 0
    private var baseTimeSize = 0f
    private var baseDateSize = 0f
    private var showTime = true
    private var showDate = true

    private var clock: Clock? = null
    private val update: () -> Unit = { clock?.let { show(it.read()) } }

    // Formats of the last reading's time zone and hour format. A new language recreates the
    // activity, and with it this view.
    private var formatZone: String? = null
    private var format24Hour = false
    private lateinit var timeFormat: SimpleDateFormat
    private lateinit var dateFormat: SimpleDateFormat

    override fun onFinishInflate() {
        super.onFinishInflate()
        time = findViewById(R.id.home_time)
        date = findViewById(R.id.home_date)
        baseTimeSize = time.textSize
        baseDateSize = date.textSize
        weather = ClockWeatherView(context).apply {
            isFocusable = false
            visibility = View.GONE
        }
        addView(weather, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    /**
     * Shows the time and the date that are among [items], in their order, at the view's left or
     * right ([atRight]); hides those that aren't.
     */
    fun arrange(items: List<TopBarItem>, atRight: Boolean, centered: Boolean, appearance: TopBarAppearance) {
        val showTime = TopBarItem.TIME in items
        val showDate = TopBarItem.DATE in items
        val timeFirst = !showDate || items.indexOf(TopBarItem.TIME) < items.indexOf(TopBarItem.DATE)
        this.centered = centered
        this.stacked = appearance.datePlacement != DatePlacement.INLINE && showTime && showDate
        time.typeface = clockTypeface(appearance.clockFont, appearance.clockWeight)
        date.typeface = clockTypeface(appearance.clockFont, ClockWeight.REGULAR)
        weather.setTypeface(clockTypeface(appearance.clockFont, ClockWeight.MEDIUM))
        time.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseTimeSize * appearance.timeScale / 100f)
        date.setTextSize(TypedValue.COMPLEX_UNIT_PX, baseDateSize * appearance.dateScale / 100f)
        this.timeFirst = timeFirst
        this.atRight = atRight
        this.showTime = showTime
        this.showDate = showDate
        time.visibility = if (showTime) View.VISIBLE else View.INVISIBLE
        date.visibility = if (showDate) View.VISIBLE else View.INVISIBLE
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val unspecified = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val room = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val limited = MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED
        fun upTo(width: Int) =
            if (limited) MeasureSpec.makeMeasureSpec(width.coerceAtLeast(0), MeasureSpec.AT_MOST) else unspecified
        // The weather is a separate row: it does not consume the time or date's width.
        time.measure(upTo(room), unspecified)
        time.paint.getTextBounds(time.text.toString(), 0, time.text.length, timeInk)
        date.measure(upTo(if (stacked) room else room - timeWidth()), unspecified)
        weatherWidth = 0
        if (weather.visibility == View.VISIBLE && showTime && timeInk.height() > 0) {
            weather.setClockHeight(timeInk.height(), time.currentTextColor)
            weather.measure(unspecified, unspecified)
            if (!limited || weather.measuredWidth <= room) weatherWidth = weather.measuredWidth
        }
        val height = paddingTop + clockHeight() + (if (weatherWidth > 0) compactGap + weather.measuredHeight else 0) + paddingBottom
        val width = paddingLeft + occupiedWidth() + paddingRight
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec))
    }

    private fun clockHeight() = if (stacked) time.measuredHeight + date.measuredHeight + compactGap else aboveBaseline() + belowBaseline()

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val minLeft = paddingLeft
        val maxLeft = (width - paddingRight - occupiedWidth()).coerceAtLeast(minLeft)
        // Align all rows to the same horizontal center, even for long dates.
        val left = when {
            centered -> ((width - occupiedWidth()) / 2 + centerOffset).coerceIn(minLeft, maxLeft)
            atRight -> maxLeft
            else -> minLeft
        }
        val first = if (timeFirst) time else date
        val second = if (timeFirst) date else time
        if (stacked) {
            fun stack(view: View, y: Int) {
                val x = left + (occupiedWidth() - view.measuredWidth) / 2
                view.layout(x, y, x + view.measuredWidth, y + view.measuredHeight)
            }
            stack(first, paddingTop)
            stack(second, paddingTop + first.measuredHeight + compactGap)
        } else {
            val inlineLeft = left + (occupiedWidth() - contentWidth()) / 2
            place(first, inlineLeft)
            val nextLeft = if (first.visibility == View.VISIBLE) {
                inlineLeft + first.measuredWidth + gap
            } else inlineLeft
            place(second, nextLeft)
        }
        if (weatherWidth > 0) {
            val x = left + (occupiedWidth() - weatherWidth) / 2
            val y = paddingTop + clockHeight() + compactGap
            weather.layout(x, y, x + weatherWidth, y + weather.measuredHeight)
        } else weather.layout(0, 0, 0, 0)
    }

    /** Visible digit bounds relative to this clock, available after measuring. */
    val digitHeight: Int get() = if (showTime && timeInk.height() > 0) timeInk.height() else 0
    val digitCenter: Int? get() {
        if (digitHeight == 0) return null
        val baseline = if (stacked) {
            paddingTop + time.baseline + (if (timeFirst) 0 else date.measuredHeight + compactGap)
        } else paddingTop + aboveBaseline()
        return baseline + timeInk.top + digitHeight / 2
    }

    private fun occupiedWidth() = maxOf(contentWidth(), weatherWidth)

    internal fun showWeather(location: WeatherLocation?, forecast: WeatherForecast?) {
        if (location == null) {
            weather.visibility = View.GONE
            return
        }
        weather.visibility = View.VISIBLE
        val label = forecast?.let { "${it.temperature}°C" } ?: "–°C"
        weather.update(forecast?.kind ?: WeatherKind.UNKNOWN, label)
        weather.contentDescription = "${location.label}: $label · Open-Meteo"
        requestLayout()
    }

    private fun place(view: View, left: Int) {
        val top = paddingTop + aboveBaseline() - view.baseline
        view.layout(left, top, left + view.measuredWidth, top + view.measuredHeight)
    }

    /** The room the time takes from the date: none when it's hidden. */
    private fun timeWidth() = if (showTime) time.measuredWidth + gap else 0

    private fun contentWidth(): Int = when {
        showTime && showDate -> if (stacked) maxOf(time.measuredWidth, date.measuredWidth) else time.measuredWidth + gap + date.measuredWidth
        showTime -> time.measuredWidth
        showDate -> date.measuredWidth
        else -> 0
    }

    private fun aboveBaseline() = maxOf(time.baseline, date.baseline)

    private fun belowBaseline() = maxOf(below(time), below(date))

    private fun below(view: View) = view.measuredHeight - view.baseline

    /** Shows [clock]'s time, and follows it until [stop]. */
    fun start(clock: Clock) {
        stop()
        this.clock = clock
        clock.addListener(update)
        update()
        weatherController.start()
    }

    fun stop() {
        clock?.removeListener(update)
        clock = null
        weatherController.stop()
    }

    private fun show(reading: ClockReading) {
        if (reading.timeZone != formatZone || reading.uses24Hour != format24Hour) createFormats(reading)
        val now = Date(reading.epochMillis)
        time.text = timeFormat.format(now)
        date.text = dateFormat.format(now)
    }

    private fun createFormats(reading: ClockReading) {
        val locale = Locale.getDefault()
        val zone = TimeZone.getTimeZone(reading.timeZone)
        fun format(skeleton: String) =
            SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale).apply { timeZone = zone }
        timeFormat = format(if (reading.uses24Hour) TIME_24_HOUR else TIME_12_HOUR)
        dateFormat = format(DATE)
        formatZone = reading.timeZone
        format24Hour = reading.uses24Hour
    }

    // Skeletons: which fields to show. The language decides their order and punctuation.
    private companion object {
        const val TIME_24_HOUR = "Hm"
        const val TIME_12_HOUR = "hm"
        const val DATE = "EEEEdMMMM"
    }
}
