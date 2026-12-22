package com.luncher.launcher.pictures

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import com.luncher.domain.jobs.JobPriority
import com.luncher.domain.jobs.Jobs
import com.luncher.domain.pictures.OriginalsBackup
import com.luncher.domain.pictures.OriginalsBackupReport
import com.luncher.domain.pictures.Picture
import com.luncher.launcher.outside.OutsideCalls
import com.luncher.launcher.outside.Stop
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/**
 * Copies exact imported originals to an explicitly selected ordinary local Android SAF folder.
 * Internal library data is unchanged. External files are never deleted or overwritten.
 * Each file is copied and verified independently, and a partial file is visibly named as such.
 */
class ExternalOriginalsBackup(
    context: Context,
    private val jobs: Jobs,
    private val outside: OutsideCalls,
    private val pictures: () -> List<Picture>,
    private val originals: File = File(context.filesDir, "pictures"),
) : OriginalsBackup<Uri> {
    private val resolver = context.contentResolver
    private val prefs = context.getSharedPreferences("external_originals_backup", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var generation = 0L

    override fun destination(): String? = folder()?.let { treeId(it)?.replaceFirst(':', '/') }

    private fun folder() = prefs.getString("folder", null)?.let(Uri::parse)
    private fun allowed(uri: Uri): Boolean = allowedLocalTree(uri.authority, treeId(uri))
    private fun treeId(uri: Uri): String? = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()

    override fun select(folder: Uri, done: (OriginalsBackupReport?) -> Unit) {
        if (!allowed(folder)) return done(null)
        val token = ++generation
        jobs.run(JobPriority.BANNER_CACHE) {
            val granted = runCatching {
                outside.call(Stop(), 15_000, {}) {
                    resolver.takePersistableUriPermission(folder, ACCESS)
                    check(resolver.persistedUriPermissions.any { it.uri == folder && it.isReadPermission && it.isWritePermission })
                }
                true
            }.getOrDefault(false)
            main.post {
                if (token != generation || !granted) return@post done(null)
                val previous = folder()
                prefs.edit().putString("folder", folder.toString()).remove("copied").remove("verified").remove("failed").apply()
                if (previous != null && previous != folder) release(previous)
                copyBatch(folder, pictures(), done)
            }
        }
    }

    override fun backUpAll(done: (OriginalsBackupReport?) -> Unit) {
        val target = folder() ?: return done(null)
        copyBatch(target, pictures(), done)
    }

    override fun imported(picture: Picture) {
        val target = folder() ?: return
        copyBatch(target, listOf(picture)) {}
    }

    override fun disable() {
        generation++
        val previous = folder()
        prefs.edit().clear().apply()
        previous?.let(::release)
    }

    override fun lastReport(): OriginalsBackupReport? =
        if (!prefs.contains("failed")) null else OriginalsBackupReport(
            prefs.getInt("copied", 0), prefs.getInt("verified", 0), prefs.getInt("failed", 0),
        )

    private fun release(uri: Uri) {
        jobs.run(JobPriority.BANNER_CACHE) {
            if (folder() == uri) return@run
            runCatching { outside.call(Stop(), 15_000, {}) { resolver.releasePersistableUriPermission(uri, ACCESS) } }
        }
    }

    private enum class Result { COPIED, VERIFIED, FAILED }
    private fun copyBatch(target: Uri, batch: List<Picture>, done: (OriginalsBackupReport?) -> Unit) {
        val token = generation
        var index = 0
        var copied = 0
        var verified = 0
        var failed = 0
        fun next() {
            if (generation != token || folder() != target) return done(null)
            if (index >= batch.size) {
                val report = OriginalsBackupReport(copied, verified, failed)
                prefs.edit().putInt("copied", copied).putInt("verified", verified).putInt("failed", failed).apply()
                return done(report)
            }
            val picture = batch[index]
            jobs.run(JobPriority.BANNER_CACHE) {
                val stop = Stop()
                val result = if (generation != token || folder() != target) Result.FAILED else try {
                    outside.call(stop, 60_000, {}) { copyOne(target, picture) { stop.isStopped || generation != token } }
                } catch (_: Exception) {
                    Result.FAILED
                } finally {
                    stop.stop()
                }
                main.post {
                    when (result) {
                        Result.COPIED -> copied++
                        Result.VERIFIED -> verified++
                        Result.FAILED -> failed++
                    }
                    index++
                    next()
                }
            }
        }
        next()
    }

    private data class Child(val id: String, val name: String)
    private fun children(tree: Uri): List<Child> {
        val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        return resolver.query(childUri, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(Child(cursor.getString(0), cursor.getString(1)))
            }
        } ?: error("Unable to read backup folder")
    }
    private fun document(tree: Uri, id: String) = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    private fun copyOne(tree: Uri, picture: Picture, stopped: () -> Boolean): Result {
        if (stopped() || !allowed(tree) || picture.id.value.any { it !in 'a'..'f' && it !in '0'..'9' } || picture.id.value.length != 32)
            return Result.FAILED
        val source = File(originals, picture.id.value)
        if (!source.isFile || source.length() != picture.bytes) return Result.FAILED
        val hash = source.inputStream().use { fingerprint(it, picture.bytes, stopped) } ?: return Result.FAILED
        if (!hash.startsWith(picture.id.value)) return Result.FAILED
        val type = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
            BitmapFactory.decodeFile(source.path, it)
        }.outMimeType ?: "application/octet-stream"
        val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
            ?: picture.name.substringAfterLast('.', "").takeIf { it.matches(Regex("[A-Za-z0-9]{1,10}")) }
            ?: "img"
        val stem = backupStem(picture.name, picture.id.value)
        val there = children(tree)
        fun matches(uri: Uri) = runCatching {
            resolver.openInputStream(uri)?.use { fingerprint(it, picture.bytes, stopped) } == hash
        }.getOrDefault(false)
        // If a backup under a previous name is in the same folder, reuse it only when bytes match.
        for (other in there.filter { it.name.contains("--${picture.id.value}") && !it.name.contains(".partial") }) {
            if (stopped()) return Result.FAILED
            if (matches(document(tree, other.id))) return Result.VERIFIED
        }
        val names = there.mapTo(HashSet()) { it.name }
        fun freeName(prefix: String, ext: String): String {
            var number = 1
            while (true) {
                val candidate = if (number == 1) "$prefix.$ext" else "$prefix-$number.$ext"
                if (candidate !in names) return candidate
                number++
            }
        }
        val finalName = freeName(stem, extension)
        val tempName = freeName("$stem.partial", extension)
        val parent = document(tree, DocumentsContract.getTreeDocumentId(tree))
        if (stopped()) return Result.FAILED
        val temporary = DocumentsContract.createDocument(resolver, parent, type, tempName) ?: return Result.FAILED
        // Never open an existing document for writing, even if a provider ignored our new name.
        if (there.any { document(tree, it.id) == temporary }) return Result.FAILED
        source.inputStream().use { input ->
            resolver.openOutputStream(temporary, "w")?.use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    if (stopped()) return Result.FAILED
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                output.flush()
            } ?: return Result.FAILED
        }
        if (stopped() || !matches(temporary)) return Result.FAILED
        // A newly created name may have appeared concurrently; don't request a conflicting rename.
        if (children(tree).any { it.name == finalName }) return Result.FAILED
        val finished = DocumentsContract.renameDocument(resolver, temporary, finalName) ?: return Result.FAILED
        return if (matches(finished)) Result.COPIED else Result.FAILED
    }

    companion object {
        private const val ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        private const val LOCAL_PROVIDER = "com.android.externalstorage.documents"

        /** A SAF local-storage subfolder only: reject app-private and Android-managed directories. */
        internal fun allowedLocalTree(authority: String?, documentId: String?): Boolean {
            if (authority != LOCAL_PROVIDER || documentId == null) return false
            val volume = documentId.substringBefore(':')
            val relative = documentId.substringAfter(':', "")
            if (volume != "primary" && !volume.matches(Regex("[A-Fa-f0-9-]+"))) return false
            val parts = relative.split('/')
            return relative.isNotBlank() && parts.none { it.isBlank() || it == "." || it == ".." } &&
                !parts.first().equals("Android", true)
        }

        internal fun backupStem(name: String, id: String): String {
            val base = name.substringBeforeLast('.', name)
                .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
                .trim().trim('.').take(40).ifBlank { "picture" }
            return "$base--$id"
        }

        internal fun fingerprint(stream: InputStream, bytes: Long, stopped: () -> Boolean): String? {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var count = 0L
            while (true) {
                if (stopped()) return null
                val size = stream.read(buffer)
                if (size < 0) break
                count += size
                if (count > bytes) return null
                digest.update(buffer, 0, size)
            }
            if (count != bytes) return null
            return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        }
    }
}
