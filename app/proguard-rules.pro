# zstd is called from native code by name
-keep class com.github.luben.zstd.** { *; }
-dontwarn com.github.luben.zstd.**
# Readable crash reports
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-dontwarn com.google.errorprone.**
