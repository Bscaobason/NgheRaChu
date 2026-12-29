// Kotlin 2.1.21 thay 2.0.21: bản 2.0.21 crash K2 (FileAnalysisException
// "source must not be null") khi biên dịch app, và chỉ được kiểm chứng với
// AGP tới 8.5/Gradle tới 8.8 trong khi dự án dùng AGP 8.7.3/Gradle 8.9.
plugins {
    id("com.android.application") version "8.7.3" apply false
    id("org.jetbrains.kotlin.android") version "2.1.21" apply false
}
