package com.luncher.launcher.pictures

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import com.luncher.domain.jobs.JobPriority
import com.luncher.domain.jobs.Jobs
import com.luncher.domain.pictures.FolderPicture
import com.luncher.domain.pictures.OriginalGraphicsFolder
import com.luncher.domain.pictures.PictureId
import com.luncher.domain.pictures.PictureLimits
import com.luncher.launcher.outside.OutsideCalls
import com.luncher.launcher.outside.OutsideReader
import com.luncher.launcher.outside.Stop
import java.io.File
import java.security.MessageDigest
import java.util.Locale

/**
 * External originals are read-only SAF documents. Only their content ID and URI are retained;
 * an original required by a file-based decoder is staged temporarily and removed after the job.
 * Legacy internal imports still work. No code in this adapter creates, renames or deletes a
 * document in the user's folder, and changing the folder keeps grants to existing references.
 */
class ExternalOriginalSources(
    context: Context,
    private val jobs: Jobs,
    private val outside: OutsideCalls,
) : OriginalGraphicsFolder<Uri> {
    private val resolver = context.contentResolver
    private val prefs = context.getSharedPreferences("external_original_sources", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val temporary = File(context.cacheDir, "original-read")
    private fun folder(): Uri? = prefs.getString("folder", null)?.let(Uri::parse)
    private fun treeId(uri: Uri): String? = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()
    private fun docId(uri: Uri): String? = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull()
    private fun allowed(uri: Uri): Boolean = ExternalOriginalsBackup.allowedLocalTree(uri.authority, treeId(uri))

    override fun destination(): String? = folder()?.let { treeId(it)?.replaceFirst(':', '/') }

    override fun select(folder: Uri, done: (Boolean) -> Unit) {
        if (!allowed(folder)) return done(false)
        jobs.run(JobPriority.PICTURE_LIBRARY) {
            val ok = runCatching {
                outside.call(Stop(), 15_000, {}) {
                    resolver.takePersistableUriPermission(folder, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    check(resolver.persistedUriPermissions.any { it.uri == folder && it.isReadPermission })
                }
                prefs.edit().putString("folder", folder.toString()).commit()
            }.getOrDefault(false)
            main.post { done(ok) }
        }
    }

    override fun deselect() {
        // An already assigned picture must still be readable after switching or deselecting.
        prefs.edit().remove("folder").apply()
    }

    /** A document generated using the currently selected tree, never an unrelated share. */
    internal fun isSelected(uri: Uri): Boolean {
        val selected = folder() ?: return false
        val tree = treeId(selected) ?: return false
        val document = docId(uri) ?: return false
        return allowed(uri) && uri.authority == selected.authority && treeId(uri) == tree &&
            belongsToTree(tree, document)
    }

    internal fun bind(picture: PictureId, uri: Uri): Boolean {
        if (!isSelected(uri)) return false
        return prefs.edit().putString("source:" + picture.value, uri.toString()).commit()
    }

    internal fun forget(picture: PictureId) {
        prefs.edit().remove("source:" + picture.value).apply()
    }

    internal fun <T> readOriginal(id: PictureId, legacy: File, stopped: () -> Boolean, read: (File) -> T?): T? {
        val source = prefs.getString("source:" + id.value, null)?.let(Uri::parse)
        if (source != null) {
            val result = withSource(source, id, stopped, read)
            if (result != null) return result
        }
        // Only legacy files, not external documents, may be read from private storage.
        return if (legacy.isFile && !stopped()) read(legacy) else null
    }

    internal fun <T> withSource(uri: Uri, id: PictureId?, stopped: () -> Boolean, read: (File) -> T?): T? {
        if (stopped() || !allowed(uri) || docId(uri)?.let { belongsToTree(treeId(uri).orEmpty(), it) } != true) return null
        temporary.mkdirs()
        val file = runCatching { File.createTempFile("external-", ".image", temporary) }.getOrNull() ?: return null
        val stop = Stop()
        try {
            val reader = OutsideReader(resolver, outside, stop)
            val digest = MessageDigest.getInstance("SHA-256")
            var count = 0L
            reader.open(uri).use { input ->
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (!stopped()) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        count += n
                        if (!PictureLimits.allowsBytes(count)) return null
                        if (id != null) digest.update(buffer, 0, n)
                        output.write(buffer, 0, n)
                    }
                }
            }
            if (stopped() || count <= 0) return null
            if (id != null && !digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }.startsWith(id.value)) return null
            return read(file)
        } catch (_: Exception) {
            // A disconnected drive, revoked permission, damaged document or failed decode.
            return null
        } finally {
            stop.stop()
            file.delete()
        }
    }

    internal fun pictures(): List<FolderPicture<Uri>>? {
        val tree = folder() ?: return null
        val treeDocument = treeId(tree) ?: return emptyList()
        val stop = Stop()
        val reader = OutsideReader(resolver, outside, stop)
        return try {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeDocument)
            val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE)
            val entries: List<Triple<Uri, String, Long>> = reader.query(children, columns) { cursor ->
                if (cursor == null) return@query emptyList()
                buildList {
                    while (cursor.moveToNext()) {
                        val id = cursor.getString(0)
                        val name = cursor.getString(1) ?: continue
                        val mime = cursor.getString(2).orEmpty()
                        val bytes = if (cursor.isNull(3)) 0L else cursor.getLong(3)
                        if (belongsToTree(treeDocument, id) && mime.startsWith("image/") && !name.startsWith(".") && PictureLimits.allowsBytes(bytes)) {
                            add(Triple(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, bytes))
                        }
                    }
                }
            }
            entries.mapNotNull { (uri, name, bytes) ->
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                runCatching { reader.open(uri).use { BitmapFactory.decodeStream(it, null, options) } }
                if (options.outWidth <= 0 || options.outHeight <= 0) null
                else FolderPicture(name, !treeDocument.startsWith("primary:"), bytes, options.outWidth,
                    options.outHeight, null, uri)
            }
        } catch (_: Exception) {
            emptyList()
        } finally { stop.stop() }
    }

    companion object {
        /** Document IDs for ExternalStorageProvider describe actual paths; don't allow siblings. */
        internal fun belongsToTree(tree: String, document: String): Boolean =
            tree.isNotBlank() && document.startsWith(tree.trimEnd('/') + "/") &&
                document.substringAfter(tree.trimEnd('/') + "/").split('/').none { it.isBlank() || it == "." || it == ".." }
    }
}
