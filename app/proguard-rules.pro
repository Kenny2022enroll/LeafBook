# LeafBook is minified in release builds. These are the parts reflection still reaches:
# kotlinx.serialization finds the generated serializer through a static companion method, and
# Room's generated code is looked up by name.

-keepattributes *Annotation*, InnerClasses, Signature, Exceptions

# kotlinx.serialization: keep the generated serializers and the classes that carry them.
-keepclassmembers class **$$serializer {
    *** serializer(...);
}
-keep,includedescriptorclasses class io.leafbook.**$$serializer { *; }
-keepclasseswithmembers class io.leafbook.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Enum values are read back by name from the database and from sync documents. The names
# themselves have to stay as they are: a release build that shortens them writes a name the
# next build cannot read back. A book stored as "EPUB" by one build comes back as something
# else by the next, and it turns into plain text that cannot be opened.
-keepclassmembers enum io.leafbook.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    public static ** *;
}

# OkHttp, when the network module is part of a release build.
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# kXML is part of the Android runtime but not of android.jar; the WebDAV listing reader names it directly.
-dontwarn org.kxml2.io.**

# Compose and AndroidX ship their own rules; this keeps stack traces readable in crash reports.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
