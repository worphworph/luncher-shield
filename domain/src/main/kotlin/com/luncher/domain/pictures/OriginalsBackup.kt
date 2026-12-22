package com.luncher.domain.pictures

/** Explicit opt-in independent copies of original picture bytes, outside the app's own data. */
interface OriginalsBackup<Folder> {
    /** The selected folder, or null while automatic backup is off. */
    fun destination(): String?
    /** Select and persist a user-granted folder, then verify/copy all originals. Null on invalid grant. */
    fun select(folder: Folder, done: (OriginalsBackupReport?) -> Unit)
    /** Verify/copy all currently imported originals, without replacing unrelated files. */
    fun backUpAll(done: (OriginalsBackupReport?) -> Unit)
    /** Schedule a newly imported original if backup is enabled. */
    fun imported(picture: Picture)
    /** Disable future copying without deleting any files at the destination. */
    fun disable()
    /** The last batch or import result, when one completed. */
    fun lastReport(): OriginalsBackupReport?
}

data class OriginalsBackupReport(val copied: Int, val alreadyVerified: Int, val failed: Int) {
    val total get() = copied + alreadyVerified + failed
}
