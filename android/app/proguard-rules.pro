# UniFFI/JNA bindings rely on JNI callbacks and @Structure.FieldOrder reflection.
-keepattributes Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations
-keep class uniffi.sc_ffi.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-keep class * implements com.sun.jna.Callback { *; }
-keep class * extends com.sun.jna.Structure { *; }
-keep class * implements com.sun.jna.Structure$ByValue { *; }
-keep class * implements com.sun.jna.Structure$ByReference { *; }
-dontwarn java.awt.**
-dontwarn javax.naming.**
-dontwarn org.codehaus.mojo.animal_sniffer.**

# DataDome SDK ships its own consumer keep rules in its AAR; suppress optional platform refs.
-dontwarn co.datadome.sdk.**

# OkHttp optional JVM/Conscrypt/BouncyCastle integrations
-dontwarn okhttp3.**
-dontwarn okio.**

# Strip verbose and debug logs in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
