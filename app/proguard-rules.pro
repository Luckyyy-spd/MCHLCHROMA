# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# Preserve line number information for debugging stack traces.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# === OkHttp ===
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class okhttp3.** { *; }
-keep class okio.** { *; }

# === Gson ===
-keep class com.google.gson.** { *; }
-keepattributes Signature
-keepattributes *Annotation*

# === ZXing (QR Code) ===
-keep class com.google.zxing.** { *; }
-keep class com.journeyapps.** { *; }

# === Firebase ===
-keep class com.google.firebase.** { *; }
-dontwarn com.google.firebase.**

# === ESCPOS Thermal Printer ===
-keep class com.dantsu.escposprinter.** { *; }

# === CameraX ===
-keep class androidx.camera.** { *; }

# === Keep BuildConfig fields (injected secrets) ===
-keep class com.photobooth.app.BuildConfig { *; }

# === Keep data classes used with JSON parsing ===
-keep class com.photobooth.app.ImageKitStorageHelper$UploadResult { *; }
-keep class com.photobooth.app.ImgBBStorageHelper$UploadResult { *; }