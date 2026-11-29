# UniFFI bindings call into the native library through JNA, which looks classes up by name.
-keep class com.sun.jna.** { *; }
-keep class * extends com.sun.jna.** { *; }
-keep class fr.messenfeur.core.ffi.** { *; }
