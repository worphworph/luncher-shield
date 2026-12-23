package com.luncher.launcher.settings;
import android.os.Bundle;

interface IShieldDiagnosticsService {
    Bundle readDiagnostics(boolean includeCpu) = 1;
    boolean forceStopPackage(String packageName) = 2;
    Bundle readInventory() = 3;
    void destroy() = 16777114;
}
