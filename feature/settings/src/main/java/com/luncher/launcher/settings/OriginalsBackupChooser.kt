package com.luncher.launcher.settings

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast

/** The folder contains authoritative external originals; Luncher asks only for read access. */
internal fun Activity.showOriginalsBackup() {
    val source = graph.originalGraphicsFolder ?: return
    val destination = source.destination()
    val message = buildString {
        append(getString(R.string.settings_originals_backup_explainer))
        append("\n\n")
        append(if (destination == null) getString(R.string.settings_originals_backup_off) else
            getString(R.string.settings_originals_backup_folder, destination))
    }
    val dialog = com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setTitle(R.string.settings_originals_backup)
        .setMessage(message)
        .setPositiveButton(R.string.settings_originals_backup_choose) { _, _ -> chooseOriginalsFolder() }
        .setNegativeButton(android.R.string.cancel, null)
    if (destination != null) {
        dialog.setNeutralButton(R.string.settings_originals_backup_disable) { _, _ ->
            com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setMessage(R.string.settings_originals_backup_disable_confirm)
                .setPositiveButton(R.string.settings_originals_backup_disable) { _, _ ->
                    source.deselect()
                    showOriginalsBackup()
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
    }
    dialog.show()
}

@Suppress("DEPRECATION")
private fun Activity.chooseOriginalsFolder() {
    try {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
        }, ORIGINALS_BACKUP_REQUEST)
    } catch (_: ActivityNotFoundException) {
        com.luncher.launcher.ui.LuncherAlertDialogBuilder(this).setMessage(R.string.settings_originals_backup_picker_missing)
            .setPositiveButton(android.R.string.ok, null).show()
    }
}

/** Invoke first on SettingsActivity.onActivityResult. */
internal fun Activity.handleOriginalsBackupResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
    if (requestCode != ORIGINALS_BACKUP_REQUEST) return false
    if (resultCode != Activity.RESULT_OK) return true
    val uri = data?.data
    val granted = data?.flags ?: 0
    val source = graph.originalGraphicsFolder
    if (uri == null || source == null || (granted and Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
        showSourceError()
        return true
    }
    source.select(uri) { ok ->
        if (isFinishing || isDestroyed) return@select
        if (ok) showOriginalsBackup() else showSourceError()
    }
    return true
}

private fun Activity.showSourceError() {
    Toast.makeText(this, R.string.settings_originals_backup_invalid, Toast.LENGTH_LONG).show()
}

private const val ORIGINALS_BACKUP_REQUEST = 16490
