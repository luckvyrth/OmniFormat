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
