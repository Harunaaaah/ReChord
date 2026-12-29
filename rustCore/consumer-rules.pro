# Keep UniFFI / JNA classes intact under R8 release shrinking.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class uniffi.rechord_core.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class com.music.bitchord.rust.ReChordNative {
    native <methods>;
}
-dontwarn java.awt.**
