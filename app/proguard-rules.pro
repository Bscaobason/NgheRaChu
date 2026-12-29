# NewPipeExtractor dùng Rhino JS để giải mã chữ ký YouTube.
# Bản release hiện không minify, nhưng giữ sẵn rule nếu bật sau này.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter { *; }
-dontwarn org.mozilla.javascript.tools.**
-keep class org.schabi.newpipe.extractor.** { *; }
