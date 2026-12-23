package com.luncher.launcher.settings

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Build
import android.view.InputDevice
import java.util.Locale

/** One-shot read of the system's most recently reported battery level on Android 10–11.
 * No pairing, scan, GATT connection, receiver, background work or local device identifiers.
 * The legacy method is non-SDK and may be unavailable; do not circumvent restrictions.
 */
internal object ShieldRemoteBattery {
    @SuppressLint("MissingPermission")
    fun read(context:Context):Int? {
        if(Build.VERSION.SDK_INT !in 29..30) return null
        return runCatching {
            val inputNames=InputDevice.getDeviceIds().asSequence().mapNotNull { id ->
                InputDevice.getDevice(id)?.takeIf { it.isEnabled && !it.isVirtual && it.isExternal }?.name
            }.toList()
            if(inputNames.none(::isShieldRemote)) return@runCatching null
            val adapter=context.getSystemService(BluetoothManager::class.java)?.adapter ?: return@runCatching null
            if(!adapter.isEnabled) return@runCatching null
            val bonded=adapter.bondedDevices.toList()
            val index=uniqueCandidate(inputNames,bonded.map { it.name }) ?: return@runCatching null
            // UnsupportedAppUsage on Android 11: ordinary reflection only. The framework's
            // method itself returns unknown for disconnected devices and missing reports.
            val reported=BluetoothDevice::class.java.getMethod("getBatteryLevel").invoke(bonded[index])
            validPercent(reported)
        }.getOrNull()
    }

    private fun isShieldRemote(name:String?)=when(name?.trim()?.lowercase(Locale.ROOT)) {
        "shield remote","nvidia shield remote" -> true
        else -> false
    }

    /** A single remote can register several input collections; ambiguous bonded devices are rejected. */
    internal fun uniqueCandidate(inputNames:Collection<String>,bondedNames:List<String?>):Int? {
        if(inputNames.none(::isShieldRemote)) return null
        return bondedNames.indices.filter { isShieldRemote(bondedNames[it]) }.singleOrNull()
    }

    internal fun validPercent(value:Any?):Int?=(value as? Int)?.takeIf { it in 0..100 }
}
