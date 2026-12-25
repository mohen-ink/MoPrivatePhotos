# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.mohen.mophotos.**$$serializer { *; }
-keepclassmembers class com.mohen.mophotos.** { *** Companion; }
-keepclasseswithmembers class com.mohen.mophotos.** { kotlinx.serialization.KSerializer serializer(...); }

# ZXing
-dontwarn com.google.zxing.**
