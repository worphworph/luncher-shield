package com.luncher.domain.pictures

/** A user-selected read-only folder containing the authoritative originals for new graphics. */
interface OriginalGraphicsFolder<Folder> {
    fun destination(): String?
    fun select(folder: Folder, done: (Boolean) -> Unit)
    /** Stop listing the folder, retaining existing references and files. */
    fun deselect()
}
