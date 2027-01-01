# ProGuard / R8 rules for Neko release builds (minifyEnabled = true, shrinkResources = true).

# ---------------------------------------------------------------------------------------------
# kotlinx.serialization
# ---------------------------------------------------------------------------------------------
# Generated serializers() methods and @Serializable models referenced reflectively by the
# runtime. Compose/Retrofit DTOs under core.network also switch on serializer descriptors.
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclassmembers class <1> {
    static <1>$Companion Companion;
    static **$* *;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.neko.tv.core.network.**$$serializer { *; }
-keep,includedescriptorclasses class com.neko.tv.core.network.**$Companion { *; }
-keepclasseswithmembers class com.neko.tv.core.network.** {
    @kotlinx.serialization.Serializable <fields>;
}
-keep,includedescriptorclasses class com.neko.tv.core.tmdb.**$$serializer { *; }
-keep,includedescriptorclasses class com.neko.tv.core.tmdb.**$Companion { *; }
-keepclasseswithmembers class com.neko.tv.core.tmdb.** {
    @kotlinx.serialization.Serializable <fields>;
}
-keep class com.neko.tv.core.tmdb.TmdbApi { *; }
-keep,includedescriptorclasses class com.neko.tv.core.mdblist.**$$serializer { *; }
-keep,includedescriptorclasses class com.neko.tv.core.mdblist.**$Companion { *; }
-keepclasseswithmembers class com.neko.tv.core.mdblist.** {
    @kotlinx.serialization.Serializable <fields>;
}
-keep class kotlinx.serialization.** { *; }
-dontwarn kotlinx.serialization.**

# ---------------------------------------------------------------------------------------------
# Retrofit + OkHttp
# ---------------------------------------------------------------------------------------------
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-keepclasseswithmembers class * {
    @retrofit2.http.* <methods>;
}
-keep,allowobfuscation,allowshrinking interface retrofit2.Call
-keep,allowobfuscation,allowshrinking class retrofit2.Response
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation
-keep class retrofit2.** { *; }
-keepattributes Exceptions
-keepclasseswithmembers class com.neko.tv.core.network.EmbyApi { *; }
# Retrofit >= 2.11 uses InvocationHandler on a dynamic proxy; keep default method support.
-keep class * implements java.lang.reflect.InvocationHandler { *; }
-if interface * { @retrofit2.http.* public *** *(...); }
-keep,allowobfuscation interface <1>

# ---------------------------------------------------------------------------------------------
# Media3 / ExoPlayer
# ---------------------------------------------------------------------------------------------
-dontwarn androidx.media3.**
-keep class androidx.media3.** { *; }
-keep interface androidx.media3.** { *; }
-keep class com.google.common.util.concurrent.** { *; }
-dontwarn com.google.common.util.concurrent.**
-keepclassmembers class * implements androidx.media3.common.Player$Listener { *; }
-keepclasseswithmembers class * extends androidx.media3.common.Player { *; }
# Jellyfin Media3 FFmpeg audio decoder extension: loaded reflectively by DefaultRenderersFactory
# (also covered by the androidx.media3 keep above; AAR consumer rules keep JNI native methods).
-keep class androidx.media3.decoder.ffmpeg.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# ---------------------------------------------------------------------------------------------
# Hilt / Dagger / javax.inject
# ---------------------------------------------------------------------------------------------
-keep class dagger.hilt.** { *; }
-keep class javax.inject.** { *; }
-keep class * extends dagger.hilt.android.internal.managers.ViewComponentManager$FragmentContextWrapper { *; }
-keep class * extends dagger.hilt.android.lifecycle.HiltViewModel { *; }
-keep class * extends dagger.hilt.android.internal.lifecycle.* { *; }
-keepclasseswithmembers class * {
    @dagger.hilt.android.qualifiers.* <fields>;
}
-keepclassmembers class * {
    @javax.inject.Inject <init>(...);
    @javax.inject.Inject <fields>;
    @javax.inject.Provides <methods>;
}
-keepclasseswithmembers class * {
    @javax.inject.Inject <init>(...);
}
-keep class com.neko.tv.EmbyTvApplication { *; }
-keep class com.neko.tv.MainActivity { *; }
-keep class com.neko.tv.feature.player.PlayerActivity { *; }
-keep class * extends android.app.Activity { *; }
-keep class * extends android.app.Application { *; }

# ---------------------------------------------------------------------------------------------
# libmpv (dev.jdtech.mpv:libmpv) — JNI calls into MPVLib / listeners by name
# ---------------------------------------------------------------------------------------------
-keep class dev.jdtech.mpv.MPVLib { *; }
-keep class dev.jdtech.mpv.MPVLib$* { *; }
-dontwarn dev.jdtech.mpv.**

# ---------------------------------------------------------------------------------------------
# Coil 3
# ---------------------------------------------------------------------------------------------
-dontwarn coil3.**
-keep class coil3.** { *; }
-keep class * extends coil3.ComponentRegistry { *; }

# ---------------------------------------------------------------------------------------------
# DataStore / Protobuf-lite (no protobuf here, but preferences datastore references okio)
# ---------------------------------------------------------------------------------------------
-dontwarn androidx.datastore.**
-keep class androidx.datastore.preferences.core.** { *; }

# Coroutines debug/agent names referenced by kotlinx.coroutines internals.
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}

# Enums serialized in Retrofit/DataStore and Compose reflection.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep Kotlin metadata for reflection-based libraries (Hilt/Compose compiler output).
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-keep class kotlin.Metadata { *; }
# ---------------------------------------------------------------------------------------------
# AkDanmaku fork (MIT) + pure-Java libGDX/Ashley (Apache-2.0)
# ---------------------------------------------------------------------------------------------
-keep class com.neko.tv.core.danmaku.engine.** { *; }
-keep interface com.neko.tv.core.danmaku.engine.** { *; }
-dontwarn com.badlogic.gdx.**
-dontwarn com.badlogic.ashley.**
-dontwarn com.badlogic.gdx.backends.android.AndroidFragmentApplication
-dontwarn com.badlogic.gdx.utils.GdxBuild
-dontwarn com.badlogic.gdx.jnigen.BuildTarget*
-dontwarn com.badlogic.gdx.graphics.g2d.freetype.FreetypeBuild
-keep class com.badlogic.gdx.controllers.android.AndroidControllers
