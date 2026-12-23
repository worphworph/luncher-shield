package com.luncher.launcher.settings

import android.app.Activity
import android.app.AlertDialog
import com.luncher.launcher.ui.applyPopupAppearance
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout

/** A remote-friendly location search and explicit choice; weather stays off until one is chosen. */
internal fun Activity.chooseWeather() {
    val selected = WeatherPreferences.read(this)
    com.luncher.launcher.ui.LuncherAlertDialogBuilder(this)
        .setTitle(R.string.settings_weather)
        .setMessage(getString(R.string.settings_weather_location, selected?.label ?: getString(R.string.settings_weather_off)))
        .setPositiveButton(R.string.settings_weather_city) { _, _ -> searchWeatherCity(this) }
        .setNeutralButton(R.string.settings_weather_disable) { _, _ -> WeatherPreferences.write(this, null) }
        .setNegativeButton(android.R.string.cancel, null)
        .show()
}

private fun searchWeatherCity(activity: Activity) {
    val input = EditText(activity).apply {
        hint = activity.getString(R.string.settings_weather_city_hint)
        setSingleLine(true)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
    }
    val container = LinearLayout(activity).apply {
        val inset = (24 * resources.displayMetrics.density).toInt()
        setPadding(inset, 0, inset, 0)
        addView(input, LinearLayout.LayoutParams(-1, -2))
    }
    val dialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(activity)
        .setTitle(R.string.settings_weather_city)
        .setView(container)
        .setPositiveButton(R.string.settings_weather_search, null)
        .setNegativeButton(android.R.string.cancel, null).create()
    dialog.setOnShowListener {
        dialog.applyPopupAppearance()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val city = input.text.toString().trim()
            if (city.length < 2) {
                input.error = activity.getString(R.string.settings_weather_city_hint)
                return@setOnClickListener
            }
            dialog.dismiss()
            findWeatherCities(activity, city)
        }
    }
    input.requestFocus()
    dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    dialog.show()
}

private fun findWeatherCities(activity: Activity, city: String) {
    val progress = com.luncher.launcher.ui.LuncherAlertDialogBuilder(activity).setMessage(R.string.settings_weather_searching)
        .setNegativeButton(android.R.string.cancel, null).show()
    Thread {
        val results = runCatching { WeatherApi.search(city) }
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed || !progress.isShowing) return@runOnUiThread
            progress.dismiss()
            val places = results.getOrNull()
            if (places.isNullOrEmpty()) {
                com.luncher.launcher.ui.LuncherAlertDialogBuilder(activity).setMessage(if (places == null) R.string.settings_weather_unavailable else R.string.settings_weather_no_results)
                    .setPositiveButton(R.string.settings_weather_city) { _, _ -> searchWeatherCity(activity) }
                    .setNegativeButton(android.R.string.cancel, null).show()
            } else {
                com.luncher.launcher.ui.LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_weather_choose_location)
                    .setItems(places.map { it.label }.toTypedArray()) { _, which ->
                        WeatherPreferences.write(activity, places[which])
                    }.setNegativeButton(android.R.string.cancel, null).show()
            }
        }
    }.apply { name = "weather-location"; isDaemon = true }.start()
}
