-keep class com.relicmp.noxora.core.nativeengine.NativeEngineBridge {
    native <methods>;
    public static void onNativeTelemetry(long, long, int, float, float);
    public static void onNativeCrash(int, java.lang.String);
}

-keep class com.relicmp.noxora.data.model.** { *; }
-keep class com.relicmp.noxora.domain.display.** { *; }
-keep class com.relicmp.noxora.**JsonAdapter { *; }
-keep class com.relicmp.noxora.ui.components.** { *; }
-keepclassmembers class * {
    @com.squareup.moshi.Json <fields>;
}
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations
-dontwarn okio.**
