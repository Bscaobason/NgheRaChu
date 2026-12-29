import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Ký cố định để cài đè: CI truyền đường dẫn keystore + mật khẩu qua biến môi
// trường (từ GitHub Secrets). CI FAIL nếu thiếu secrets khi build release,
// để bản đầu không bị ký sai khóa. Tuyệt đối không commit keystore/mật khẩu
// vào repo (repo public).
val keystorePath: String? = System.getenv("ANDROID_KEYSTORE_PATH")?.takeIf { it.isNotBlank() }
val keystorePassword: String? = System.getenv("ANDROID_KEYSTORE_PASSWORD")?.takeIf { it.isNotBlank() }
val keyAliasName: String? = System.getenv("ANDROID_KEY_ALIAS")?.takeIf { it.isNotBlank() }
val keyPasswordValue: String? = System.getenv("ANDROID_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val hasReleaseSigning = keystorePath != null && File(keystorePath).isFile &&
    keystorePassword != null && keyAliasName != null && keyPasswordValue != null

android {
    namespace = "com.basoncao.ngherachu"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.basoncao.ngherachu"
        minSdk = 26
        targetSdk = 35
        versionCode = 2
        versionName = "1.1.0"

        // Chỉ arm64-v8a: thư viện TinyASR build cho aarch64-linux-android.
        ndk {
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17 -O2 -fvisibility=hidden"
                arguments += "-DANDROID_STL=c++_static"
            }
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = File(keystorePath!!)
                storePassword = keystorePassword
                keyAlias = keyAliasName
                // Biến môi trường phải khác tên thuộc tính: trùng tên thì
                // vế phải bị hiểu là thuộc tính SigningConfig (null).
                keyPassword = keyPasswordValue
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipeExtractor dùng API Java mới hơn Android cũ (minSdk 26 < 33)
        isCoreLibraryDesugaringEnabled = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        // Model .gz đã nén sẵn, không nén lại trong APK.
        jniLibs {
            useLegacyPackaging = false
        }
    }
    androidResources {
        noCompress += "gzipdata"
    }
}

// Kotlin mới không còn đọc android.kotlinOptions như trước: ghim JVM target
// 17 tường minh cho cả Kotlin lẫn Java để không lệch nhau (build #4 đỏ vì
// Kotlin lấy 21 theo JDK máy build còn Java lấy 1.8 mặc định).
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

tasks.withType<JavaCompile>().configureEach {
    sourceCompatibility = JavaVersion.VERSION_17.toString()
    targetCompatibility = JavaVersion.VERSION_17.toString()
}

dependencies {
    // Lấy luồng audio-only từ YouTube/SoundCloud/PeerTube/Bandcamp (GPL-3.0).
    // Bản ổn định mới nhất kiểm chứng 29/12/2026: v0.27.2 (19/12/2026).
    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.27.2")
    // Dịch offline trên máy (model tải lần đầu khi dùng, ~30 MB/ngôn ngữ).
    // Kiểm chứng 29/12/2026: bản ổn định 17.0.3 theo tài liệu ML Kit.
    implementation("com.google.mlkit:translate:17.0.3")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs_nio:2.1.5")
    testImplementation("junit:junit:4.13.2")
}
