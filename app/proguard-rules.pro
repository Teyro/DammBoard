# Eigener Code bleibt vollständig (Widgets, Empfänger, Reflexion, JSON) – R8 schrumpft nur die Bibliotheken.
-keep class de.oejendorferdamm.** { *; }
-dontwarn org.jetbrains.annotations.**
# USB-Kamera (UVCAndroid): JNI ruft Java-Klassen beim Namen auf
-keep class com.herohan.** { *; }
-keep class com.serenegiant.** { *; }
-keepclasseswithmembernames class * { native <methods>; }
-dontwarn com.herohan.**
-dontwarn com.serenegiant.**
