# Crash reports and the in-app log read stack traces; keep line numbers so a renamed
# class still points at a useful place.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Verbose logging is pure cost in a shipped build (string building on hot paths).
-assumenosideeffects class android.util.Log {
    public static *** v(...);
    public static *** d(...);
}

# Moshi reflective models persisted in existing queues and content caches.
# Generated DTO adapters and Retrofit use the libraries' bundled consumer rules.
-keep class com.applemusicktv.data.model.** { *; }
-keep class com.applemusicktv.ui.viewmodel.HomeSection { *; }
-keep class com.applemusicktv.ui.screens.BrowseShelf { *; }

# Local FFmpeg jar has no bundled consumer rules; its JNI library resolves these names.
-keep class androidx.media3.decoder.ffmpeg.** { *; }


# GeckoView: the Java layer is driven from native code, so nothing may be renamed or
# stripped. R8 also sees optional platform classes it cannot resolve on minSdk 23.
-keep class org.mozilla.geckoview.** { *; }
-keepclassmembers class org.mozilla.geckoview.** { *; }
-dontwarn org.mozilla.geckoview.**

# GeckoView 136 pulls SnakeYAML in for its add-on manifest parser. SnakeYAML has an
# optional JavaBeans introspection path; Android has no java.beans, and GeckoView never
# asks for that path, so the missing classes are expected rather than a packaging bug.
-dontwarn java.beans.**

# The extension's native-message delegate is invoked through a GeckoView interface, so
# keep its method names and the callback interface intact. Guarded with -if because the class
# only exists in the "full" flavor; the SE build has no bridge to keep.
-if class com.applemusicktv.ui.auth.GeckoSignInBridge
-keep class com.applemusicktv.ui.auth.GeckoSignInBridge { *; }
-keep class com.applemusicktv.ui.auth.GeckoSignInBridge$Listener { *; }
