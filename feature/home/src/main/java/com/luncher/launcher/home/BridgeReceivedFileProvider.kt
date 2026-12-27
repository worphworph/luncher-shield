package com.luncher.launcher.home

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import java.util.Locale

/** Non-exported, read-only provider: the only issued grants are for exact clicked file URIs. */
class BridgeReceivedFileProvider : ContentProvider() {
    override fun onCreate():Boolean=true

    @Suppress("DEPRECATION")
    private fun resolve(uri:Uri):File? {
        val owner=context ?: return null
        if(Build.VERSION.SDK_INT<30 || !Environment.isExternalStorageManager() || uri.scheme!="content" ||
            uri.authority!=owner.packageName+".bridge.received" || uri.query!=null || uri.fragment!=null) return null
        val parts=uri.pathSegments
        if(parts.size!=3 || parts[0]!="file" || parts[1] !in setOf("root","legacy") ||
            !BridgeFileNotification.validFilename(parts[2])) return null
        return runCatching {
            val root=Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).canonicalFile
            val folder=if(parts[1]=="root") root else File(root,"TV Bridge")
            if(folder.canonicalFile!=folder) return null
            val file=File(folder,parts[2])
            file.takeIf { it.canonicalFile==it && it.isFile && it.canRead() }
        }.getOrNull()
    }

    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
        if(mode!="r") throw FileNotFoundException("Read only")
        val file=resolve(uri) ?: throw FileNotFoundException("File unavailable")
        return ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri:Uri):String? {
        val file=resolve(uri) ?: return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase(Locale.ROOT))
            ?: "application/octet-stream"
    }

    override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor? {
        val file=resolve(uri) ?: return null
        val columns=(projection?.toList() ?: listOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE))
            .filter { it==OpenableColumns.DISPLAY_NAME || it==OpenableColumns.SIZE }
        return MatrixCursor(columns.toTypedArray(),1).apply {
            val row=newRow()
            columns.forEach { if(it==OpenableColumns.DISPLAY_NAME) row.add(file.name) else row.add(file.length()) }
        }
    }

    override fun insert(uri:Uri,values:ContentValues?):Uri?=throw UnsupportedOperationException("Read only")
    override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?):Int=throw UnsupportedOperationException("Read only")
    override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?):Int=throw UnsupportedOperationException("Read only")

    companion object {
        internal fun uri(packageName:String,root:File,file:File):Uri {
            val location=if(file.parentFile==root.canonicalFile) "root" else "legacy"
            require(file.parentFile==root.canonicalFile || file.parentFile==File(root.canonicalFile,"TV Bridge"))
            require(BridgeFileNotification.validFilename(file.name))
            return Uri.Builder().scheme("content").authority(packageName+".bridge.received")
                .appendPath("file").appendPath(location).appendPath(file.name).build()
        }
    }
}
