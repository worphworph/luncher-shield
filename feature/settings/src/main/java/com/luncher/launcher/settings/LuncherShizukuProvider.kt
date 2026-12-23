package com.luncher.launcher.settings

/** No automatic Sui/root initialization. Provider is enabled only on supported API levels. */
class LuncherShizukuProvider:rikka.shizuku.ShizukuProvider() {
    override fun onCreate():Boolean {
        rikka.shizuku.ShizukuProvider.disableAutomaticSuiInitialization()
        return super.onCreate()
    }
}
