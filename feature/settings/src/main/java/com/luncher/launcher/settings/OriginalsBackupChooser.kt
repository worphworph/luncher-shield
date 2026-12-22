package com.luncher.launcher.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import com.luncher.domain.pictures.OriginalsBackupReport
import com.luncher.domain.pictures.OriginalsBackup
import android.net.Uri

/** The destination is a user's ordinary storage folder, not an app-owned directory. */
internal fun Activity.showOriginalsBackup() {
    val backup = graph.originalsBackup ?: return
    val destination = backup.destination()
    val message = buildString {
        append(getString(R.string.settings_originals_backup_explainer))
        append("\n\n")
        append(if (destination == null) getString(R.string.settings_originals_backup_off) else
            getString(R.string.settings_originals_backup_folder, destination))
        backup.lastReport()?.let { append("\n"); append(reportText(it)) }
    }
    val dialog = AlertDialog.Builder(this).setTitle(R.string.settings_originals_backup)
        .setMessage(message)
        .setPositiveButton(R.string.settings_originals_backup_choose) { _, _ -> chooseOriginalsFolder() }
        .setNegativeButton(android.R.string.cancel, null)
    if (destination != null) {
        dialog.setNeutralButton(R.string.settings_originals_backup_run) { _, _ ->
            showBackupProgress { done -> backup.backUpAll(done) }
        }
        // More controls including disable appear in an extra simple remote-friendly list.
        dialog.setNegativeButton(R.string.settings_originals_backup_options) { _, _ ->
            AlertDialog.Builder(this).setTitle(R.string.settings_originals_backup)
                .setItems(arrayOf(getString(R.string.settings_originals_backup_disable), getString(android.R.string.cancel))) { _, option ->
                    if (option == 0) confirmDisableOriginalsBackup(backup)
                }.show()
        }
    }
    dialog.show()
}

private fun Activity.confirmDisableOriginalsBackup(backup: OriginalsBackup<Uri>) {
    AlertDialog.Builder(this).setMessage(R.string.settings_originals_backup_disable_confirm)
        .setPositiveButton(R.string.settings_originals_backup_disable) { _, _ ->
            backup.disable()
            showOriginalsBackup()
        }
        .setNegativeButton(android.R.string.cancel, null).show()
}

@Suppress("DEPRECATION")
private fun Activity.chooseOriginalsFolder() {
    try {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
        }, ORIGINALS_BACKUP_REQUEST)
    } catch (_: ActivityNotFoundException) {
        AlertDialog.Builder(this).setMessage(R.string.settings_originals_backup_picker_missing)
            .setPositiveButton(android.R.string.ok, null).show()
    }
}

/** Invoke first on SettingsActivity.onActivityResult; true means no other handler should run. */
internal fun Activity.handleOriginalsBackupResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
    if (requestCode != ORIGINALS_BACKUP_REQUEST) return false
    if (resultCode != Activity.RESULT_OK) return true
    val uri = data?.data
    val granted = data?.flags ?: 0
    val needed = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    val backup = graph.originalsBackup
    if (uri == null || backup == null || (granted and needed) != needed) {
        showBackupError()
        return true
    }
    showBackupProgress { done -> backup.select(uri, done) }
    return true
}

private fun Activity.showBackupProgress(operation: ((OriginalsBackupReport?) -> Unit) -> Unit) {
    val progress = AlertDialog.Builder(this)
        .setTitle(R.string.settings_originals_backup)
        .setMessage(R.string.settings_originals_backup_working)
        .setNegativeButton(R.string.settings_originals_backup_background, null)
        .show()
    operation { report ->
        if (isFinishing || isDestroyed) return@operation
        progress.dismiss()
        if (report == null) showBackupError() else {
            AlertDialog.Builder(this).setTitle(R.string.settings_originals_backup)
                .setMessage(reportText(report))
                .setPositiveButton(android.R.string.ok) { _, _ -> showOriginalsBackup() }.show()
        }
    }
}

private fun Activity.reportText(report: OriginalsBackupReport): String =
    getString(R.string.settings_originals_backup_report, report.copied, report.alreadyVerified, report.failed)

private fun Activity.showBackupError() {
    Toast.makeText(this, R.string.settings_originals_backup_invalid, Toast.LENGTH_LONG).show()
}

private const val ORIGINALS_BACKUP_REQUEST = 16490
