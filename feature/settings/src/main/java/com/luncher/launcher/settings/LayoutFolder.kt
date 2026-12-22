package com.luncher.launcher.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Explicit user-selected shared folder. Only new, named layout JSON files are written here. */
internal class LayoutFolder(context: Context) {
    private val resolver = context.contentResolver
    private val prefs = context.getSharedPreferences("layout_folder", Context.MODE_PRIVATE)
    private fun folder(): Uri? = prefs.getString("folder", null)?.let(Uri::parse)
    fun name(): String? = folder()?.let { DocumentsContract.getTreeDocumentId(it).replaceFirst(':', '/') }
    fun select(uri: Uri) {
        val id = DocumentsContract.getTreeDocumentId(uri)
        require(allowed(uri.authority, id))
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        check(resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission })
        check(prefs.edit().putString("folder", uri.toString()).commit())
    }
    fun clear() { prefs.edit().remove("folder").apply() }

    data class Entry(val name: String, val uri: Uri)

    fun entries(): List<Entry> {
        val folder = folder() ?: return emptyList()
        val treeId = DocumentsContract.getTreeDocumentId(folder)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, treeId)
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE)
        return resolver.query(children, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0)
                    val name = cursor.getString(1)
                    if (id.startsWith("$treeId/") && name.startsWith(PREFIX) && name.endsWith(".json", true) &&
                        cursor.getString(2) != DocumentsContract.Document.MIME_TYPE_DIR) {
                        add(Entry(name, DocumentsContract.buildDocumentUriUsingTree(folder, id)))
                    }
                }
            }
        }?.sortedByDescending { it.name } ?: error("Cannot list layout folder")
    }

    fun save(name: String, bytes: ByteArray) {
        val folder = checkNotNull(folder())
        require(bytes.size <= MAX_BYTES)
        val parent = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val time = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(Date())
        val safe = name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").trim().trim('.').take(70).ifBlank { "Layout" }
        val file = checkNotNull(DocumentsContract.createDocument(resolver, parent, "application/json", "$PREFIX$safe-$time.json"))
        resolver.openOutputStream(file)?.use { it.write(bytes) } ?: error("Cannot write layout")
        check(read(file).contentEquals(bytes)) { "Layout verification failed" }
    }

    fun read(uri: Uri): ByteArray {
        return resolver.openInputStream(uri)?.use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(output.size() + n <= MAX_BYTES)
                output.write(buffer, 0, n)
            }
            output.toByteArray()
        } ?: error("Cannot read layout")
    }

    companion object {
        private const val PREFIX = "Luncher-layout-"
        private const val MAX_BYTES = 1_048_576
        internal fun allowed(authority: String?, id: String): Boolean {
            if (authority != "com.android.externalstorage.documents") return false
            val volume = id.substringBefore(':')
            val path = id.substringAfter(':', "")
            val parts = path.split('/')
            return (volume == "primary" || volume.matches(Regex("[A-Fa-f0-9-]+"))) &&
                path.isNotBlank() && parts.none { it.isBlank() || it == "." || it == ".." } &&
                !parts.first().equals("Android", true)
        }
    }
}
