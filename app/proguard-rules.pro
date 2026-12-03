# Release builds are not minified by default (see build.gradle.kts). Rules kept for opt-in shrinking.
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class com.ultron.capture.**$$serializer { *; }
-keepclassmembers class com.ultron.capture.** { *** Companion; }
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
