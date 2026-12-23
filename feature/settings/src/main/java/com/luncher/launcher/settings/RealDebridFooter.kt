package com.luncher.launcher.settings

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import com.luncher.domain.accounts.RealDebridAccount
import com.luncher.domain.appearance.ColorRoles
import com.luncher.launcher.ui.LuncherAlertDialogBuilder
import com.luncher.launcher.ui.roundRect
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** A footer independent of the menu's list. All work is bound to Settings' visible lifetime. */
internal class RealDebridFooter(private val activity: Activity, private val account: RealDebridAccount) {
    private val footer = activity.findViewById<View>(R.id.settings_rd_footer)
    private val row = activity.findViewById<View>(R.id.settings_rd_row)
    private val label = activity.findViewById<TextView>(R.id.settings_rd_status)
    private val main = Handler(Looper.getMainLooper())
    private val generation = AtomicInteger()
    private var executor: ExecutorService? = null
    private var dialog: AlertDialog? = null
    private var current: RealDebridAccount.Status? = null

    init {
        footer.visibility = View.VISIBLE
        row.setOnClickListener { options() }
    }

    fun style(roles: ColorRoles) {
        val radius = 8f * activity.resources.displayMetrics.density
        footer.background = roundRect(roles.surfaceHigh, radius)
        activity.findViewById<View>(R.id.settings_rd_separator).setBackgroundColor(roles.outlineVariant)
    }

    fun start() {
        if (executor != null) return
        executor = Executors.newSingleThreadExecutor()
        refresh(false)
    }

    fun stop() {
        generation.incrementAndGet()
        main.removeCallbacksAndMessages(null)
        val old = dialog
        dialog = null
        old?.dismiss()
        executor?.shutdownNow()
        executor = null
    }

    private fun <T> work(action: (() -> Boolean) -> T, done: (T) -> Unit) {
        val pool = executor ?: return
        val token = generation.incrementAndGet()
        pool.execute {
            val result = action { generation.get() != token || Thread.currentThread().isInterrupted }
            main.post { if (generation.get() == token && executor != null) done(result) }
        }
    }

    private fun refresh(force: Boolean) {
        if (current == null) label.setText(R.string.settings_rd_loading)
        work({ account.refresh(force) }, ::show)
    }

    private fun show(value: RealDebridAccount.Status) {
        current = value
        val now = System.currentTimeMillis()
        val date = value.expiresAt?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it)) }
        val days = value.daysLeft(now)
        val base = when {
            !value.linked -> activity.getString(R.string.settings_rd_not_linked)
            value.needsLink -> activity.getString(R.string.settings_rd_relink)
            value.premium == null -> activity.getString(R.string.settings_rd_no_status)
            value.premium == false || days == 0L -> if (date != null) activity.getString(R.string.settings_rd_expired,date) else activity.getString(R.string.settings_rd_free)
            date != null && days != null -> activity.getString(if (days <= 7) R.string.settings_rd_soon else R.string.settings_rd_active, days, date)
            else -> activity.getString(R.string.settings_rd_no_status)
        }
        label.text = base + if (value.unavailable && value.checkedAt != null && !value.needsLink)
            activity.getString(R.string.settings_rd_stale) else ""
    }

    private fun options() {
        val value = current
        if (value == null) return
        if (!value.linked) { connect(); return }
        dialog?.dismiss()
        dialog = LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_rd_title)
            .setItems(arrayOf(activity.getString(R.string.settings_rd_refresh),
                activity.getString(R.string.settings_rd_connect), activity.getString(R.string.settings_rd_disconnect))) { _, item ->
                dialog = null
                when (item) {
                    0 -> refresh(true)
                    1 -> connect()
                    2 -> confirmDisconnect()
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun confirmDisconnect() {
        dialog = LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_rd_disconnect)
            .setMessage(R.string.settings_rd_disconnect_confirm)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                dialog = null
                work({ account.disconnect(); RealDebridAccount.Status() }, ::show)
            }.show()
    }

    private fun connect() {
        dialog?.dismiss()
        val loading = LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_rd_title)
            .setMessage(R.string.settings_rd_loading).setNegativeButton(android.R.string.cancel, null).show()
        dialog = loading
        loading.setOnDismissListener { if (dialog === loading) { generation.incrementAndGet(); dialog = null } }
        work({ account.begin() }) { code ->
            if (!loading.isShowing) return@work
            dialog = null
            loading.dismiss()
            if (code == null) {
                android.widget.Toast.makeText(activity, R.string.settings_rd_auth_failed, android.widget.Toast.LENGTH_LONG).show()
                return@work
            }
            val authorization = LuncherAlertDialogBuilder(activity).setTitle(R.string.settings_rd_connect)
                .setMessage(activity.getString(R.string.settings_rd_device_code, code.displayCode))
                .setNegativeButton(android.R.string.cancel, null).show()
            dialog = authorization
            authorization.setOnDismissListener {
                if (dialog === authorization) {
                    dialog = null
                    generation.incrementAndGet()
                    main.removeCallbacksAndMessages(null)
                }
            }

            fun next(interval: Int) {
                main.postDelayed({
                    if (dialog !== authorization || !authorization.isShowing || executor == null) return@postDelayed
                    work({ stopped -> account.poll(code, stopped) }) polled@ { result ->
                        if (dialog !== authorization || !authorization.isShowing) return@polled
                        when (result) {
                            RealDebridAccount.Poll.Pending -> next(interval)
                            RealDebridAccount.Poll.SlowDown -> next((interval + 5).coerceAtMost(120))
                            RealDebridAccount.Poll.Failed -> {
                                dialog = null
                                authorization.dismiss()
                                android.widget.Toast.makeText(activity, R.string.settings_rd_auth_failed, android.widget.Toast.LENGTH_LONG).show()
                            }
                            is RealDebridAccount.Poll.Linked -> {
                                dialog = null
                                authorization.dismiss()
                                show(result.status)
                            }
                        }
                    }
                }, interval * 1000L)
            }
            next(code.intervalSeconds)
        }
    }
}
