package com.luncher.launcher.home

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import com.luncher.domain.appearance.adaptiveForeground
import com.luncher.launcher.ui.AdaptiveTheme
import com.luncher.launcher.ui.PopupAppearance
import com.luncher.launcher.ui.stateColors
import java.util.Locale

/** Display-only type recognition. No filesystem query until Open file is selected. */
internal fun receivedFileIconRes(filename: String): Int = when (filename.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
    "pdf" -> R.drawable.home_file_pdf
    "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "avif", "heic", "heif", "tif", "tiff", "ico" -> R.drawable.home_file_picture
    "apk", "apks", "xapk", "apkm" -> R.drawable.home_file_apk
    "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "zst" -> R.drawable.home_file_archive
    "mp3", "flac", "wav", "ogg", "opus", "m4a", "aac" -> R.drawable.home_file_audio
    "mp4", "mkv", "webm", "avi", "mov", "m4v", "mpeg", "mpg", "ts" -> R.drawable.home_file_video
    "txt", "md", "doc", "docx", "odt", "rtf", "csv", "xls", "xlsx", "json", "xml", "srt", "ass", "vtt" -> R.drawable.home_file_text
    else -> R.drawable.home_file_generic
}

internal fun receivedFileIcon(context: Context, filename: String, row: Boolean): Drawable? =
    context.getDrawable(receivedFileIconRes(filename))?.mutate()?.apply {
        val style = PopupAppearance.read(context)
        val focus = AdaptiveTheme.focusColor(style.color)
        val selected = focus?.let(::adaptiveForeground)
            ?: if (style.foreground == Color.WHITE) Color.BLACK else Color.WHITE
        if (row) setTintList(stateColors(style.foreground, selected)) else setTint(style.foreground)
    }

/** A single readable filename, wrapped beside a larger file-type icon. The scroll container also
 * accommodates unusually long names or larger menu text settings without shrinking the type. */
internal fun receivedFileDetailView(context: Context, filename: String): android.widget.ScrollView {
    fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
    val row = android.widget.LinearLayout(context).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        setPadding(dp(24), dp(16), dp(24), dp(16))
        addView(android.widget.ImageView(context).apply {
            setImageDrawable(receivedFileIcon(context, filename, false))
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, android.widget.LinearLayout.LayoutParams(dp(56), dp(56)))
        addView(android.widget.TextView(context).apply {
            text = filename
            textSize = 18f
            setSingleLine(false)
            setTextColor(PopupAppearance.read(context).foreground)
        }, android.widget.LinearLayout.LayoutParams(0, android.view.ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(16)
        })
    }
    return android.widget.ScrollView(context).apply {
        isFillViewport = false
        addView(row, android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
    }
}
