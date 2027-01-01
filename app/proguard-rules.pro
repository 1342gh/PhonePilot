# Keep rules for kotlinx.serialization and Shizuku.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.phonepilot.android.**$$serializer { *; }
-keepclassmembers class com.phonepilot.android.** { *** Companion; }
-keepclasseswithmembers class com.phonepilot.android.** { kotlinx.serialization.KSerializer serializer(...); }
# LSPosed loads the module entry class by name from META-INF/xposed/java_init.list.
-keep class com.phonepilot.android.xposed.** { *; }
-dontwarn io.github.libxposed.**
