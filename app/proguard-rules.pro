# Keep Hilt / WorkManager workers & Room WorkDatabase_Impl (R8 full mode)
-keepclassmembers class * extends androidx.work.Worker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keepclassmembers class * extends androidx.work.CoroutineWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep class * extends androidx.room.RoomDatabase {
    public <init>();
}
-keep class androidx.work.impl.WorkDatabase_Impl { *; }

# FFmpegKit: rely on AAR consumer proguard.txt (FFmpegKitConfig & AbiDetect) + JNI callback models
-keep class com.arthenica.ffmpegkit.FFmpegKitConfig { *; }
-keep class com.arthenica.ffmpegkit.AbiDetect { *; }
-keep class com.arthenica.ffmpegkit.Log { *; }
-keep class com.arthenica.ffmpegkit.Statistics { *; }
-dontwarn com.arthenica.**

# AndroidSVG: keep public entry class AND all internal parser enums (SVGParser$SVGAttr,
# SVGParser$SVGElem, CSSParser$MediaType, SVG$Unit, etc. rely on Enum.values()/name() lookup maps
# and androidsvg-aar ships zero consumer ProGuard rules; R8 full mode aggressively unboxes/renames enums).
-keep class com.caverock.androidsvg.SVG { *; }
-keep enum com.caverock.androidsvg.** { *; }
-dontwarn com.caverock.androidsvg.**

# PdfBox-Android: rely on AAR consumer proguard.txt (SecurityHandler & documentinterchange)
# plus keep COSObjectable(COSDictionary) constructors reflected by PDNumberTreeNode.
-keep class com.tom_roush.pdfbox.android.PDFBoxResourceLoader { *; }
-keepclassmembers class * implements com.tom_roush.pdfbox.pdmodel.common.COSObjectable {
    public <init>(com.tom_roush.pdfbox.cos.COSDictionary);
}
-dontwarn com.tom_roush.pdfbox.**
-dontwarn com.tom_roush.fontbox.**
-dontwarn org.bouncycastle.**
-dontwarn java.awt.**
-dontwarn org.slf4j.**

# Persisted domain enums (JSON recipes/history, SharedPreferences, Pinned Shortcuts/QS Tile):
# preserve values()/valueOf(String) across future R8 full-mode upgrades.
-keepclassmembers enum com.omniformat.app.domain.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Preserve native JNI method names across release R8 shrinking (e.g., FFmpegKit, bundled codecs).
-keepclasseswithmembernames class * {
    native <methods>;
}

# Strip verbose/debug/info Logcat calls in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static boolean isLoggable(java.lang.String, int);
}

# ML Kit Offline OCR + Firebase ComponentDiscovery (R8 full mode strips zero-arg <init>() on
# ComponentRegistrar & dynamically loaded bundled OCR creators unless members are explicitly kept!)
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    public <init>();
    java.util.List getComponents();
}
-keep class com.google.mlkit.common.internal.MlKitInitProvider { *; }
-keep class com.google.mlkit.common.sdkinternal.SharedPrefManager { *; }
-keep class com.google.mlkit.vision.text.** { *; }
-keep class com.google.android.libraries.vision.visionkit.pipeline.** { *; }
