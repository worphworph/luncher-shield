package com.luncher.launcher.settings

import android.util.Log

/** Diagnostic warnings are bounded and never contain raw dumps or stack traces. */
internal fun reportDiagnosticFailure(stage:String,error:Throwable) {
    var root=error
    repeat(4) { root.cause?.takeIf { it!==root }?.let { root=it } }
    val message=root.message?.lineSequence()?.firstOrNull()?.take(180)?.replace('\r',' ') ?: ""
    runCatching { Log.w("LuncherDeviceStatus",stage.take(48)+": "+root.javaClass.simpleName+(if(message.isNotEmpty()) " · "+message else "")) }
}

internal inline fun <T> diagnosticOrNull(stage:String,read:()->T):T? =
    runCatching(read).onFailure { reportDiagnosticFailure(stage,it) }.getOrNull()
