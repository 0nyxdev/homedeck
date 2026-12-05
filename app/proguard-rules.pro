# HomeDeck R8 rules. Debug builds are not minified.

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# kotlinx.serialization: keep generated serializers and Companion accessors.
-keepattributes *Annotation*, InnerClasses, RuntimeVisibleAnnotations, AnnotationDefault
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.homedeck.**$$serializer { *; }
-keepclassmembers class com.homedeck.** { *** Companion; }
-keepclasseswithmembers class com.homedeck.** { kotlinx.serialization.KSerializer serializer(...); }

# Room: the database class is instantiated reflectively by the generated _Impl.
-keep class * extends androidx.room.RoomDatabase
-keep class **_Impl { *; }
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# OkHttp: optional platform providers that are not on the device classpath.
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
