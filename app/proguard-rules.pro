# Project-specific R8 rules go here.

# Shizuku UserService is constructed reflectively in its shell process.
-keep class com.luncher.launcher.settings.ShieldDiagnosticsUserService { public <init>(android.content.Context); }
