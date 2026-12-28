# Keep Vosk and JNA native bindings
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-keepclassmembers class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.Library { *; }
-keep class * extends com.sun.jna.Structure { *; }
-dontwarn com.sun.jna.**

# Keep ML Kit translation classes
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**

# Keep Whisper JNI bridge & callbacks
-keep class com.offline.subtitletranslator.srt.WhisperNative { *; }
-keep interface com.offline.subtitletranslator.srt.WhisperCallback { *; }
-keep class * implements com.offline.subtitletranslator.srt.WhisperCallback { *; }
