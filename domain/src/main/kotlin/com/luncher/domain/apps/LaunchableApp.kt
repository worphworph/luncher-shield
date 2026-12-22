package com.luncher.domain.apps

/**
 * An app the home screen can start: the activity that handles its TV launcher intent.
 * Package and activity together identify it; one package can have several launchable activities.
 */
data class LaunchableApp(
    val packageName: String,
    val activityName: String,
) {
    /** Internal identity of a folder tile; never passed to Android to launch an activity. */
    val isFolder: Boolean get() = packageName == FOLDER_PACKAGE
    companion object {
        const val FOLDER_PACKAGE = "com.luncher.virtual.folder"
        fun folder(id: String) = LaunchableApp(FOLDER_PACKAGE, id)
    }
}
