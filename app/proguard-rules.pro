# R8/ProGuard rules for Personal Running Tracker

# Keep SQLCipher native library classes
-keep class net.sqlcipher.** { *; }
-keep class net.zetetic.** { *; }

# Keep MapLibre Android SDK classes
-keep class org.maplibre.** { *; }

# Keep Room database classes
-keep class androidx.room.** { *; }

# Keep app-specific classes that are accessed via reflection
-keep class dev.schrammel.personal_running_tracker.data.** { *; }
-keep class dev.schrammel.personal_running_tracker.model.** { *; }
-keep class dev.schrammel.personal_running_tracker.domain.** { *; }
-keep class dev.schrammel.personal_running_tracker.tracking.** { *; }
-keep class dev.schrammel.personal_running_tracker.settings.** { *; }

# Keep parcelable implementations
-keep class * implements android.os.Parcelable { *; }

# Keep enum values
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Remove unused kotlin-stdlib-jdk7/jdk8 (excluded in build config)
# These are already excluded via configurations.all { exclude... }

# Keep Service and BroadcastReceiver subclasses
-keep public class * extends android.app.Service { *; }
-keep public class * extends android.content.BroadcastReceiver { *; }

# Suppress warnings for missing classes
-dontwarn net.sqlcipher.**
-dontwarn net.zetetic.**
-dontwarn org.maplibre.**
-dontwarn okio.**
-dontwarn com.google.android.material.**
-dontwarn androidx.lifecycle.**
