# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Keep debug line numbers and generic signatures/annotations for Kotlinx Serialization & Compose
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*

# Kotlinx Serialization
-keepattributes *Annotation*,InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class app.gatolana.mobile.data.**$$serializer { *; }
-keepclassmembers class app.gatolana.mobile.data.** {
    *** Companion;
}
-keepclasseswithmembers class app.gatolana.mobile.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1>$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}

# Solana Mobile / Seeker Connect / Mobile Wallet Adapter 2.0
-keep class com.solanamobile.** { *; }
-keep class com.solana.mobilewalletadapter.** { *; }
-dontwarn com.solanamobile.**
-dontwarn com.solana.mobilewalletadapter.**

# Base58 / multimult
-keep class com.funkatronics.** { *; }
-keep class io.github.funkatronics.** { *; }

# CameraX & ZXing QR decoder
-keep class androidx.camera.** { *; }
-keepclassmembers class androidx.camera.camera2.Camera2Config$DefaultProvider { *; }
-keep class com.google.zxing.** { *; }

# Embedded Web3 Browser Bridge (@JavascriptInterface)
-keepattributes JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class app.gatolana.mobile.browser.BrowserFirewallBridge { *; }
