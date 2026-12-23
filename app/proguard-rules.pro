# Keep stack traces readable; upload build/outputs/mapping with every release.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# ML Kit finds its parts by name in the manifest and creates them by reflection. Its own rules keep the classes but not
# their constructors, which R8 then removes: portrait mode would crash in release builds only.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }

# The native half of portrait detection looks Java classes and methods up by name, more of them than its own rules keep.
-keep class com.google.mlkit.** { *; }
-keep class com.google.mediapipe.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }
