# Keep Kotlinx Serialization data classes used for API requests/responses
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.livetranslator.app.translation.**$$serializer { *; }
-keepclassmembers class com.livetranslator.app.translation.** {
    *** Companion;
}
-keepclasseswithmembers class com.livetranslator.app.translation.** {
    kotlinx.serialization.KSerializer serializer(...);
}
