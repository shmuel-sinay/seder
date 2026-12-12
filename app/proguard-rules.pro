# kotlinx.serialization (מודלים של היומן והתרומות בליבה)
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class il.songsorter.core.**$$serializer { *; }
-keepclassmembers class il.songsorter.core.** { *** Companion; }
-keepclasseswithmembers class il.songsorter.core.** { kotlinx.serialization.KSerializer serializer(...); }
# המאגר נטען מ-assets לפי שם
-keep class il.songsorter.core.SingerDb { *; }
