# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Keep debug line numbers, generic signatures, inner classes, and runtime annotations
# for Kotlinx Serialization, Compose, WebView @JavascriptInterface, and stack traces
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,AnnotationDefault,*Annotation*

# Kotlinx Serialization (supplements bundled META-INF/com.android.tools/r8/kotlinx-serialization-*.pro)
# Covers all @Serializable models across app.gatolana.mobile.data.** and app.gatolana.mobile.security.**
-dontnote kotlinx.serialization.**
-dontwarn kotlinx.serialization.internal.ClassValueReferences
-if @kotlinx.serialization.Serializable class app.gatolana.mobile.**
-keep,allowshrinking,allowoptimization,allowobfuscation,allowaccessmodification class <1>
-if @kotlinx.serialization.Serializable class app.gatolana.mobile.**
-keepclassmembers class <1> {
    static <1>$Companion Companion;
    public static ** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class app.gatolana.mobile.**
-keepclassmembers class <1>$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers public class app.gatolana.mobile.**$$serializer {
    private ** descriptor;
    kotlinx.serialization.KSerializer[] childSerializers();
    kotlinx.serialization.descriptors.SerialDescriptor getDescriptor();
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
    public static ** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1>$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}

# Kotlin Coroutines (reinforces bundled consumer rules for R8 Full Mode parity)
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
-keepclassmembers class kotlin.coroutines.SafeContinuation {
    volatile <fields>;
}
-keepclassmembers class kotlinx.coroutines.flow.ReadonlySharedFlow {
    kotlinx.coroutines.Job job;
}
-keepclassmembers class kotlinx.coroutines.flow.ReadonlyStateFlow {
    kotlinx.coroutines.Job job;
}
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.debug.**

# Solana Mobile / Seeker Connect / Mobile Wallet Adapter 2.0 & local WebSocket transport
-keep class com.solanamobile.** { *; }
-keep class com.solana.mobilewalletadapter.** { *; }
-keep class com.neovisionaries.ws.client.** { *; }
-dontwarn com.solanamobile.**
-dontwarn com.solana.mobilewalletadapter.**
-dontwarn com.neovisionaries.ws.client.**

# Base58 / multimult
-keep class com.funkatronics.** { *; }
-keep class io.github.funkatronics.** { *; }

# CameraX (Camera2Config$DefaultProvider is instantiated reflectively; ZXing QR decoder needs no reflection keep)
-keep public class androidx.camera.camera2.Camera2Config$DefaultProvider { *; }
-keep class * implements androidx.camera.core.CameraXConfig$Provider { *; }

# Embedded Web3 Browser Bridge (@JavascriptInterface)
-keepattributes RuntimeVisibleAnnotations
-keepclasseswithmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class app.gatolana.mobile.browser.BrowserFirewallBridge {
    @android.webkit.JavascriptInterface <methods>;
}
