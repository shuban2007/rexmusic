-keepattributes *Annotation*
-keepattributes Signature,InnerClasses,EnclosingMethod

# RexMusic Serialization & API models
-keep class com.rexmusic.app.data.spotify.model.** { *; }
-keep class com.rexmusic.app.data.downloader.model.** { *; }
-keep class com.rexmusic.app.data.lyrics.model.** { *; }
-keep class com.rexmusic.app.domain.model.** { *; }

-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}

# Room
-keep class * extends androidx.room.RoomDatabase
-dontwarn androidx.room.paging.**

# jaudiotagger (reflection / logging compatibility on Android)
-dontwarn org.jaudiotagger.**
-keep class org.jaudiotagger.** { *; }
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn java.beans.**

# Media3 & Hilt
-dontwarn androidx.media3.**
-keepclassmembers class * extends androidx.media3.common.SimpleBasePlayer { *; }

# RexMusic Application, Services & Liquid Glass
-keep class com.rexmusic.app.RexMusicApplication { *; }
-keep class com.rexmusic.app.MainActivity { *; }
-keep class com.rexmusic.app.service.** { *; }
-keep class com.kyant.backdrop.** { *; }
-keep class com.kyant.shapes.** { *; }
-keep class dev.chrisbanes.haze.** { *; }

# Retrofit / OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn retrofit2.**

# On-device yt-dlp / FFmpeg & NewPipeExtractor (Android 15 R8 compatibility)
-keep class org.apache.commons.compress.** { *; }
-keep class com.yausername.** { *; }
-dontwarn org.apache.commons.compress.**
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.tools.**
