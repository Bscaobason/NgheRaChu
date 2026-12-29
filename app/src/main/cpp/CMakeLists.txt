cmake_minimum_required(VERSION 3.22.1)
project(ngherachu CXX)

# libtinyasr.a + header tinyasr.h/tinylid.h do CI build từ upstream
# dkaraush/tinyasr (commit ghim trong .github/workflows/build.yml) rồi chép vào:
#   cpp/prebuilt/arm64-v8a/libtinyasr.a
#   cpp/include/tinyasr.h, cpp/include/tinylid.h
# Các file này không commit vào repo (xem .gitignore).
set(TINYASR_LIB "${CMAKE_CURRENT_SOURCE_DIR}/prebuilt/${ANDROID_ABI}/libtinyasr.a")
if(NOT EXISTS "${TINYASR_LIB}")
    message(FATAL_ERROR
        "Thiếu ${TINYASR_LIB}. Hãy chạy CI hoặc scripts/build-native.sh để build TinyASR upstream trước.")
endif()
if(NOT EXISTS "${CMAKE_CURRENT_SOURCE_DIR}/include/tinyasr.h")
    message(FATAL_ERROR
        "Thiếu cpp/include/tinyasr.h (header upstream do CI chép vào).")
endif()

add_library(tinyasr STATIC IMPORTED)
set_target_properties(tinyasr PROPERTIES IMPORTED_LOCATION "${TINYASR_LIB}")

add_library(ngherachu SHARED tinyasr_jni.cpp)
target_include_directories(ngherachu PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/include")
target_compile_features(ngherachu PRIVATE cxx_std_17)
# Căn trang 16 KB cho Android mới
target_link_options(ngherachu PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(ngherachu tinyasr log dl m)
