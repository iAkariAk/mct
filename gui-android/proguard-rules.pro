# R8 rules, modelled on `gui/proguard-rules.pro`; entries with no Android counterpart are omitted.
-dontwarn okio.**
-keep class okio.** { *; }
-keep interface okio.** { *; }

# Loaded through androidx-startup and reached reflectively from the picker intents.
-keep class io.github.vinceglb.filekit.** { *; }
-dontwarn io.github.vinceglb.filekit.**

-keep class io.ktor.** { *; }
-dontwarn io.ktor.**

-dontwarn **
