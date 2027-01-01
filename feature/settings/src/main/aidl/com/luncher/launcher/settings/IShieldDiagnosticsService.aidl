package com.luncher.launcher.settings;
import android.os.Bundle;

interface IShieldDiagnosticsService {
    Bundle readDiagnostics(boolean includeCpu) = 1;
    boolean forceStopPackage(String packageName) = 2;
    Bundle readInventory() = 3;
    Bundle movePackage(String packageName, String target) = 4;
    boolean rebootShield() = 5;
    Bundle readPssOnly() = 6;
    Bundle readCachedStopSnapshot() = 7;
    String stopCachedPackage(String packageName, in int[] expectedPids) = 8;
    String stopCachedPackageWithVpnGuard(String packageName, in int[] expectedPids, boolean requiresVpnGuard) = 9;
    String uninstallTilePackage(String packageName, int expectedUid) = 10;
    void destroy() = 16777114;
}
