# Keep Jetpack Compose / Material 3 / Android components intact
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

-keep class com.mrspidy32.flaregate.FlareGateApp
-keep class com.mrspidy32.flaregate.MainActivity
-keep class com.mrspidy32.flaregate.tunnel.TunnelForegroundService
-keep class com.mrspidy32.flaregate.system.TunnelTileService
-keep class com.mrspidy32.flaregate.system.FlareGateWidgetReceiver
-keep class com.mrspidy32.flaregate.system.ToggleTunnelWidgetAction
