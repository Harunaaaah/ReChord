# What extensions can reach. They are compiled apart from ReChord and look up its
# classes and methods as they run, so R8 can't see what they use: anything it
# removes, inlines away or gives another signature is gone for them.

# All of ReChord's own code, whole. Extensions may call or change any of it.
-keep class com.rechord.extension.** { *; }
-keep class com.music.bitchord.** { *; }

# Kotlin and coroutines, whole.
-keep,allowoptimization class kotlin.** { public protected *; }
-keep,allowoptimization class kotlinx.coroutines.** { public protected *; }

# Compose, whole: its inline functions leave calls to its insides in the extension.
-keep,allowoptimization class androidx.compose.runtime.** { public protected *; }
-keep,allowoptimization class androidx.compose.ui.** { public protected *; }
-keep,allowoptimization class androidx.compose.foundation.** { public protected *; }
-keep,allowoptimization class androidx.compose.animation.** { public protected *; }
-keep,allowoptimization class androidx.compose.material3.** { public protected *; }

# Keeping all of it also keeps what can start Compose's tracing, so R8 no longer sees
# that nothing does and leaves a check in every composable, which slows down the app.
-assumenosideeffects class androidx.compose.runtime.ComposerKt {
    boolean isTraceInProgress() return false;
    void traceEventStart(...);
    void traceEventEnd();
}

# The player, for ExtensionPlayback.player.
-keep,allowoptimization interface androidx.media3.common.Player { *; }
-keep,allowoptimization class androidx.media3.common.MediaItem { public *; }
