# MapLibre and Ferrostar ship their own consumer rules. Ferrostar's Rust core is
# reached through JNA, which looks classes up by name.
-keep class com.sun.jna.** { *; }
-keep class uniffi.** { *; }
-dontwarn java.awt.**
