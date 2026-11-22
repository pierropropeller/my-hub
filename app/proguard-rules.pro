# Ktor references JVM-only debug helpers that don't exist on Android.
-dontwarn java.lang.management.**
-dontwarn org.slf4j.impl.**
# Ktor server picks up its engine/config through reflection in places.
-keep class io.ktor.server.cio.** { *; }
-keep class io.ktor.server.engine.** { *; }
