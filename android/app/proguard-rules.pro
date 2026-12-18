# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-dontnote kotlinx.serialization.**
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class ai.scriptum.ocr.**$$serializer { *; }
-keepclassmembers class ai.scriptum.ocr.** {
    *** Companion;
}
# Retrofit service interfaces
-keep,allowobfuscation,allowshrinking interface retrofit2.Call
-keep,allowobfuscation,allowshrinking class retrofit2.Response
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation
-keep interface ai.scriptum.ocr.data.remote.ScriptumApi { *; }
# OpenCV JNI
-keep class org.opencv.** { *; }
# SQLCipher JNI
-keep class net.zetetic.database.** { *; }
-keep class net.zetetic.database.sqlcipher.** { *; }
# ML Kit
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn org.slf4j.**
# Keep crash stack traces readable (mapping.txt is generated for deobfuscation)
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
