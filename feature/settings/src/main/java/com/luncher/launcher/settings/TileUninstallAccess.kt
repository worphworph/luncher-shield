package com.luncher.launcher.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings

/** A read-only availability check when the menu opens, and one bounded Shizuku call only after OK. */
object TileUninstallAccess {
    data class Target(val packageName:String,val uid:Int,val updated:Long)
    enum class Result { REMOVED, FAILED, UNCONFIRMED, UNAVAILABLE }

    fun candidate(context:Context,name:String,configuredVpn:String?):Target? {
        if(Build.VERSION.SDK_INT<26 || !ProcessManagement.validPackage(name,context.packageName)) return null
        return runCatching {
            if(!DeviceShizukuPreference(context).enabled) return null
            if(UninstallProtection.isProtected(name,context.packageName,UninstallProtection.selected(context))) return null
            val pm=context.packageManager
            val info=pm.getPackageInfo(name,0)
            val app=info.applicationInfo ?: return null
            if(!app.enabled || app.uid<10_000 || (app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP))!=0) return null
            val input=Settings.Secure.getString(context.contentResolver,Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.let(ComponentName::unflattenFromString)?.packageName ?: return null
            val home=pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),PackageManager.MATCH_DEFAULT_ONLY)
                ?.activityInfo?.packageName ?: return null
            if(!TileUninstallPolicy.eligible(name,context.packageName,input,home,configuredVpn)) return null
            if(pm.queryIntentServices(Intent("android.net.VpnService").setPackage(name),0).isNotEmpty()) return null
            // pingBinder does not start Shizuku; never request permission or start its manager here.
            if(DeviceShizukuClient(context){}.status()!=DeviceShizukuClient.Status.AUTHORIZED) return null
            Target(name,app.uid,info.lastUpdateTime)
        }.getOrNull()
    }

    /** Revalidate the captured identity after the user's confirmation. Never fall back to another app. */
    fun uninstall(context:Context,target:Target,configuredVpn:String?):Result {
        if(candidate(context,target.packageName,configuredVpn)!=target) return Result.UNAVAILABLE
        val response=DeviceShizukuClient(context){}.uninstallTilePackage(target.packageName,target.uid)
        return Result.entries.firstOrNull { it.name==response } ?: Result.UNCONFIRMED
    }
}
