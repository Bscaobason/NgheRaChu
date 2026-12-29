// Toolchain đồng bộ: NewPipeExtractor v0.27.2 biên dịch bằng Kotlin 2.5.0
// (metadata 2.5.0) nên Kotlin plugin phải là 2.5.0, bản cũ hơn từ chối đọc
// metadata và crash biên dịch. Kotlin 2.5.0 cần AGP tối thiểu 8.8.2 và
// Gradle 8.14 trở lên: dùng AGP 8.13.0 + Gradle 8.14.3 (workflow).
plugins {
    id("com.android.application") version "8.13.0" apply false
    id("org.jetbrains.kotlin.android") version "2.5.0" apply false
}
