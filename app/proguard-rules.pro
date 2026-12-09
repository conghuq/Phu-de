# JNA rules for Vosk offline speech recognition
-keepclassmembers class * extends com.sun.jna.Structure { *; }
-keep class com.sun.jna.** { *; }
-dontwarn com.sun.jna.**

# Vosk API rules
-keep class org.vosk.** { *; }
-keepclassmembers class org.vosk.** { *; }
-dontwarn org.vosk.**

-keepclasseswithmembernames class * {
    native <methods>;
}
