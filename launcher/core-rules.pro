# Core Builds Launcher and the Core Keys add-on: shrink, never rename.
# The two APKs start each other's classes by name (LauncherActivity,
# CoreKeysService, MediaListener in Bridge.kt and the adb page), and readable
# stack traces matter more than the few KB obfuscation would save.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# Named across the two APKs; kept even in the APK that does not declare them.
-keep class tv.corebuilds.launcher.LauncherActivity
-keep class tv.corebuilds.launcher.CoreKeysService
-keep class tv.corebuilds.launcher.MediaListener
-keep class tv.corebuilds.launcher.BridgeProvider
