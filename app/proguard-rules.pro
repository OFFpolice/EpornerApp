# Add project specific ProGuard rules here.
# For more details, see http://developer.android.com/guide/developing/tools/proguard.html

# Keep model classes and generated adapters for Moshi JSON parsing
-keep class com.offpolice.eporner.model.** { *; }
-keepclassmembers class com.offpolice.eporner.model.** { *; }
-keep class com.offpolice.eporner.model.*JsonAdapter { *; }

# Retrofit & OkHttp rules
-keepattributes Signature, InnerClasses, EnclosingMethod
-keepattributes *Annotation*
-dontwarn okhttp3.**
-dontwarn retrofit2.**
-keep class retrofit2.** { *; }
-keepclasseswithmembers class * {
    @retrofit2.http.* <methods>;
}

# Media3 / ExoPlayer rules
-keep class androidx.media3.common.** { *; }
-keep class androidx.media3.exoplayer.** { *; }
-keep class androidx.media3.ui.** { *; }
-dontwarn androidx.media3.**

# Chaquopy rules
-keep class com.chaquo.python.** { *; }
-dontwarn com.chaquo.python.**

# Coil rules
-keep class coil.** { *; }
-dontwarn coil.**

# Kotlin Coroutines
-keepclassmembers class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**

# Keep R classes and fields for resource lookups
-keepclassmembers class **.R$* {
    public static <fields>;
}
-keep class **.R$* { *; }

# Keep Moshi
-dontwarn com.squareup.moshi.**
-keep class com.squareup.moshi.** { *; }
-keep interface com.squareup.moshi.** { *; }

