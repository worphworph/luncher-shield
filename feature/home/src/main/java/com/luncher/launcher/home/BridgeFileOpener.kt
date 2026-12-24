package com.luncher.launcher.home

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import android.widget.Toast
import java.util.Locale
import java.util.UUID

/** Only the actual shell UID/package and exact bridge notification format can offer a file action. */
internal object BridgeFileNotification {
    private const val PREFIX = "termux_bridge_file_"

    fun validFilename(value: String): Boolean =
        value.length in 1..255 && value == value.trim() && value != "." && value != ".." &&
            value.none { it == '/' || it == '\\' || it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }

    fun filename(pkg: String, uid: Int, tag: String?, title: String, text: String?, opPkg: String?): String? {
        if (pkg != "com.android.shell" || opPkg != "com.android.shell" || uid != 2000 || title != "Termux Bridge" || tag?.startsWith(PREFIX) != true || text == null) return null
        val id = tag.removePrefix(PREFIX)
        val canonical = runCatching { UUID.fromString(id).toString() }.getOrNull()
        if (canonical == null || !canonical.equals(id, ignoreCase = true)) return null
        return text.takeIf(::validFilename)
    }
}

/** No process/service or storage access until the user selects Open file. The SAF grant is only
 * for the exact Downloads/TV Bridge subfolder and is read-only. */
internal class BridgeFileOpener(private val activity: Activity) {
    private var pending: String? = null

    fun open(filename: String) {
        if (!BridgeFileNotification.validFilename(filename)) return
        val grant = activity.contentResolver.persistedUriPermissions.firstOrNull { it.isReadPermission && validTree(it.uri) }
        if (grant != null) {
            openFrom(grant.uri, filename)
            return
        }
        pending = filename
        val request = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        if (Build.VERSION.SDK_INT >= 26) request.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(AUTHORITY, FOLDER))
        toast(R.string.home_bridge_choose_folder)
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(request, CHOOSE_FOLDER)
        } catch (_: android.content.ActivityNotFoundException) {
            pending = null
            toast(R.string.home_bridge_picker_unavailable)
        }
    }

    fun folderResult(result: Int, data: Intent?) {
        val filename = pending ?: return
        pending = null
        if (result != Activity.RESULT_OK) return
        val uri = data?.data
        if (uri == null || !validTree(uri) || (data?.flags ?: 0) and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) {
            toast(R.string.home_bridge_choose_folder)
            return
        }
        try {
            activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            openFrom(uri, filename)
        } catch (_: SecurityException) {
            toast(R.string.home_bridge_file_unavailable)
        }
    }

    private fun openFrom(tree: Uri, filename: String) {
        val resolver = activity.contentResolver
        val document = runCatching {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, FOLDER)
            val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
            resolver.query(children, columns, null, null, null)?.use { cursor ->
                var match: Pair<Uri, String?>? = null
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) != filename || cursor.getString(0) != "$FOLDER/$filename" ||
                        cursor.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                    if (match != null) return@use null
                    match = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)) to cursor.getString(2)
                }
                match
            }
        }.getOrNull()
        if (document == null) {
            toast(R.string.home_bridge_file_unavailable)
            return
        }
        val (uri, providerMime) = document
        val launch = viewIntent(uri, filename, providerMime)
        try {
            activity.startActivity(launch)
        } catch (_: android.content.ActivityNotFoundException) {
            // An APK must only reach the system package installer, never a generic handler.
            val fallback = fallbackChooser(launch)
            if (fallback == null) toast(R.string.home_bridge_viewer_unavailable)
            else try {
                activity.startActivity(fallback)
            } catch (_: android.content.ActivityNotFoundException) {
                toast(R.string.home_bridge_viewer_unavailable)
            } catch (_: SecurityException) {
                toast(R.string.home_bridge_file_unavailable)
            }
        } catch (_: SecurityException) {
            toast(R.string.home_bridge_file_unavailable)
        }
    }

    private fun toast(text: Int) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    companion object {
        const val CHOOSE_FOLDER = 30291
        private const val APK_MIME = "application/vnd.android.package-archive"

        internal fun viewIntent(uri: Uri, filename: String, providerMime: String?): Intent {
            val extension = filename.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val mime = if (extension == "apk") APK_MIME
                else providerMime?.takeIf { it.isNotBlank() && it != "application/octet-stream" && it != APK_MIME }
                    ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
            return Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        internal fun fallbackChooser(launch: Intent): Intent? =
            if (launch.type == APK_MIME) null else Intent.createChooser(
                Intent(launch).setDataAndType(launch.data, "*/*"), null
            )
        private const val AUTHORITY = "com.android.externalstorage.documents"
        private const val FOLDER = "primary:Download/TV Bridge"
        fun validTree(uri: Uri): Boolean = uri.scheme == "content" && uri.authority == AUTHORITY &&
            uri.pathSegments.firstOrNull() == "tree" && runCatching { DocumentsContract.getTreeDocumentId(uri) == FOLDER }.getOrDefault(false)
    }
}
