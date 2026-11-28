# Keep all app classes (prevent stripping Activities, Fragments, Hilt entry points)
-keep class com.ooustream.iptv.** { *; }

# Retrofit
-keepattributes Signature
-keepattributes *Annotation*
-keep class retrofit2.** { *; }
-keepclasseswithmembers class * {
    @retrofit2.http.* <methods>;
}

# Gson - keep generic type info for deserialization
-keepattributes SerializedName
-keepattributes EnclosingMethod
-keepattributes InnerClasses
-keep class com.google.gson.** { *; }
-keep class * implements com.google.gson.TypeAdapterFactory
-keep class * implements com.google.gson.JsonSerializer
-keep class * implements com.google.gson.JsonDeserializer
-keepclassmembers,allowobfuscation class * {
    @com.google.gson.annotations.SerializedName <fields>;
}

# Retrofit - keep generic signatures for ParameterizedType
-keep,allowobfuscation,allowshrinking interface retrofit2.Call
-keep,allowobfuscation,allowshrinking class retrofit2.Response
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**

# Room
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *

# Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}

# Media3
-keep class androidx.media3.** { *; }

# Jellyfin FFmpeg decoder extension (native .so + JNI classes, checked via reflection in AudioLogger)
-keep class org.jellyfin.** { *; }
-keep class androidx.media3.decoder.ffmpeg.** { *; }

# libVLC (fullscreen engine, player/vlc/). libvlcjni.so resolves Java classes BY NAME in JNI_OnLoad
# (FindClass on IMedia$Slave and friends). If R8 strips or renames them the process exits with
# JNI_ERR on first use — that was every "VLC crash" from v3.5.6 to v3.5.10. Never narrow this rule.
-keep class org.videolan.** { *; }
-keep interface org.videolan.** { *; }

# Hilt
-keep class dagger.hilt.** { *; }
-keep class * extends dagger.hilt.android.internal.managers.ViewComponentManager$FragmentContextWrapper { *; }

# In-app trailer player: the YouTube IFrame page calls back into YouTubePlayerBridge via
# @JavascriptInterface (reflection from the WebView). The library ships no consumer rules.
-keep class com.pierfrancescosoffritti.androidyoutubeplayer.** { *; }
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
