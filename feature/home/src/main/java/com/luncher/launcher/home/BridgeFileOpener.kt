package com.luncher.launcher.home

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import java.io.File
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

/** Only a user click triggers access. Android 11 disallows SAF grants for Download itself;
 * use the app's explicitly granted all-files access, but offer only exact read-only file URIs. */
internal class BridgeFileOpener(private val activity: Activity) {
    private var pending: String? = null

    fun open(filename: String) {
        if (!BridgeFileNotification.validFilename(filename)) return
        if (Build.VERSION.SDK_INT >= 30) {
            if (Environment.isExternalStorageManager()) {
                openDirect(filename)
                return
            }
            pending = filename
            toast(R.string.home_bridge_choose_storage_access)
            val request = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:"+activity.packageName))
            try {
                @Suppress("DEPRECATION")
                activity.startActivityForResult(request, CHOOSE_STORAGE_ACCESS)
            } catch (_: android.content.ActivityNotFoundException) {
                pending=null
                toast(R.string.home_bridge_picker_unavailable)
            } catch (_: SecurityException) {
                pending=null
                toast(R.string.home_bridge_file_unavailable)
            }
            return
        }
        val grant = activity.contentResolver.persistedUriPermissions.firstOrNull {
            it.isReadPermission && validTree(it.uri) && treeFolder(it.uri)==FOLDER
        }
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

    fun storageAccessResult() {
        val filename=pending ?: return
        pending=null
        if(Build.VERSION.SDK_INT>=30 && Environment.isExternalStorageManager()) openDirect(filename)
        else toast(R.string.home_bridge_file_unavailable)
    }

    @Suppress("DEPRECATION")
    private fun openDirect(filename:String) {
        val root=Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val file=resolveDownload(root,filename)
        if(file==null) {
            toast(R.string.home_bridge_file_unavailable)
            return
        }
        val uri=runCatching {
            BridgeReceivedFileProvider.uri(activity.packageName,root,file)
        }.getOrNull()
        if(uri==null) {
            toast(R.string.home_bridge_file_unavailable)
            return
        }
        launch(uri,filename,null)
    }

    fun folderResult(result: Int, data: Intent?) {
        val filename = pending ?: return
        pending = null
        if (result != Activity.RESULT_OK) return
        val uri = data?.data
        if (uri == null || !validTree(uri) || data.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION == 0) {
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
            val folder = treeFolder(tree) ?: return@runCatching null
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder)
            val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
            resolver.query(children, columns, null, null, null)?.use { cursor ->
                var match: Pair<Uri, String?>? = null
                while (cursor.moveToNext()) {
                    if (cursor.getString(1) != filename || cursor.getString(0) != "$folder/$filename" ||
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
        launch(uri,filename,providerMime)
    }

    private fun launch(uri:Uri, filename:String, providerMime:String?) {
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
        const val CHOOSE_STORAGE_ACCESS = 30292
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
        private const val FOLDER = "primary:Download"
        private const val LEGACY_FOLDER = "primary:Download/TV Bridge"
        private fun treeFolder(uri:Uri):String? =
            if(uri.scheme=="content" && uri.authority==AUTHORITY && uri.pathSegments.size==2 && uri.pathSegments.firstOrNull()=="tree")
                runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
                    ?.takeIf { it==FOLDER || it==LEGACY_FOLDER }
            else null
        fun validTree(uri: Uri): Boolean = treeFolder(uri)!=null

        /** Only immediate regular files, no traversal or aliases to other locations. */
        internal fun resolveDownload(root:File, filename:String):File? = runCatching {
            if(!BridgeFileNotification.validFilename(filename)) return null
            val canonicalRoot=root.canonicalFile
            val primary=File(canonicalRoot,filename)
            if(primary.canonicalFile!=primary) return null
            if(primary.exists()) {
                return primary.takeIf { it.canonicalFile==it && it.isFile && it.canRead() }
            }
            val legacy=File(canonicalRoot,"TV Bridge")
            if(legacy.canonicalFile!=legacy || !legacy.isDirectory) return null
            val previous=File(legacy,filename)
            previous.takeIf { it.canonicalFile==it && it.isFile && it.canRead() }
        }.getOrNull()

    }
}
