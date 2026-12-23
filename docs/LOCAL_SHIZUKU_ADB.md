# Optional local Shizuku lifecycle control

Only NVIDIA devices with already-enabled legacy ADB TCP at loopback 127.0.0.1:5555 are supported. Luncher never enables ADB, changes its port, shares another client's key, or exports a shell. Android's own RSA authorization prompt is required for a new app-private key in noBackupFilesDir. Explicit user control can start/stop only the installed Shizuku shell server; identity is checked against the current app APK path, build fingerprint and shell UID. After successfully opting in, one attempt per changed boot count is permitted on Home foreground, without authorization prompts or a background server.

Protocol dependency: [tananaev/adblib v1.3](https://github.com/tananaev/adblib/tree/v1.3), BSD-3-Clause, Maven coordinate com.tananaev:adblib:1.3. The public project and dependency license remain applicable. No generic shell interface is exposed. Test on device is required for first local authentication and actual starter execution.
