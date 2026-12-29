# Enum names are written into project files and settings, so they must survive shrinking unchanged.
# (Compose and Media3 bring their own rules.)
-keepclassmembers enum com.textstudio.** { *; }
# Readable crash reports.
-keepattributes SourceFile,LineNumberTable
# No verbose or debug logging in release builds, including from libraries.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
