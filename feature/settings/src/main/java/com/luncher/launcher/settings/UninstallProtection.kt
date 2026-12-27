package com.luncher.launcher.settings

import android.content.Context

/** Device Status uninstall protection; independent of cached-process and Auto-stop policies. */
internal object UninstallProtection {
    private const val PREF="uninstall_protection"
    private const val SELECTED="selected"
    private fun prefs(context:Context)=context.applicationContext.getSharedPreferences(PREF,Context.MODE_PRIVATE)

    fun selected(context:Context):Set<String> = prefs(context).getStringSet(SELECTED,emptySet()).orEmpty().toSet() - context.packageName
    fun configure(context:Context,names:Set<String>) {
        prefs(context).edit().putStringSet(SELECTED,names-context.packageName).apply()
    }

    fun isProtected(name:String,own:String,selected:Set<String>)=name==own || name in selected

    fun updatedSelection(previous:Set<String>,visible:List<String>,checked:Set<String>,own:String):Set<String> =
        ((previous-visible.toSet())+(checked.intersect(visible.toSet())))-own

    /** Stable partition preserves the user's selected sort inside each subset. */
    fun <T> protectedLast(sorted:List<T>,own:String,selected:Set<String>,name:(T)->String):List<T> =
        sorted.partition { !isProtected(name(it),own,selected) }.let { (ordinary,protected) -> ordinary+protected }
}
