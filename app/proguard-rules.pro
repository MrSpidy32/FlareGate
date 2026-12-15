# Keep Jetpack Compose / Material 3 / Android components intact
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

-keep class com.mrspidy32.flaregate.FlareGateApp { <init>(); }
-keep class com.mrspidy32.flaregate.MainActivity { <init>(); }
-keep class com.mrspidy32.flaregate.tunnel.TunnelForegroundService { <init>(); }
-keep class com.mrspidy32.flaregate.system.TunnelTileService { <init>(); }
-keep class com.mrspidy32.flaregate.system.FlareGateWidgetReceiver { <init>(); }
-keep class com.mrspidy32.flaregate.system.ToggleTunnelWidgetAction { <init>(); }

# AGP 9 R8 Full Mode strips zero-arg/Worker constructors unless kept explicitly
-keep public class * extends androidx.glance.appwidget.action.ActionCallback {
    public <init>();
}
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep class * extends androidx.startup.Initializer {
    <init>();
}
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}
