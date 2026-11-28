# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class dev.tasty.** {
    *** Companion;
}
-keepclasseswithmembers class dev.tasty.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-dontwarn org.jspecify.annotations.**
-dontwarn com.google.re2j.**
