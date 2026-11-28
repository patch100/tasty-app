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

# ML Kit (Gemini Nano) creates its component registrars by reflection. firebase-components ships
# "-keep class * implements ComponentRegistrar" with no members, and R8 full mode (the AGP 9
# default) then strips the no-arg constructor, so ML Kit init fails and checkStatus() throws.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
