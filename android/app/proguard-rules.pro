# HandMotion AI - ProGuard / R8 rules for the release build.

# Keep the gesture database model classes (Room uses reflection on entities).
-keep class com.handmotion.ai.data.** { *; }
-keep class com.handmotion.ai.domain.** { *; }

# MediaPipe Tasks Vision.
-keep class com.google.mediapipe.** { *; }
-dontwarn com.google.mediapipe.**
-keepattributes *Annotation*
-keepclasseswithmembernames class * { native <methods>; }

# Kotlin serialization. Gesture export/import and the Room JSON columns depend on it.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault,InnerClasses
-keep class kotlinx.serialization.** { *; }
-keepclassmembers class com.handmotion.ai.domain.** {
    *** Companion;
}
-keepclasseswithmembers class com.handmotion.ai.domain.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.handmotion.ai.domain.**$$serializer { *; }
-keep class com.handmotion.ai.data.**$$serializer { *; }

# Coroutines.
-dontwarn kotlinx.coroutines.**
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}

# Room.
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-dontwarn androidx.room.**

# Keep native method names used by MediaPipe.
-keepclassmembers class * {
    native <methods>;
}
