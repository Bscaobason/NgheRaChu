#!/usr/bin/env bash
# Clone TinyASR upstream đúng commit đã ghim, build libtinyasr.a cho
# aarch64-linux-android và chép thư viện + header vào cây nguồn app.
# Chạy trên CI (GitHub Actions) hoặc máy dev có Rust + Android NDK.
# Biến môi trường cần: ANDROID_NDK_HOME (hoặc ANDROID_NDK_ROOT).
set -euo pipefail

cd "$(dirname "$0")/.."

TINYASR_COMMIT="${TINYASR_COMMIT:-8bdecc4d2bdd3eb53f3c7961372f8b102ea86dd0}"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
  echo "LỖI: chưa đặt ANDROID_NDK_HOME trỏ tới Android NDK." >&2
  exit 1
fi

# Chọn thư mục toolchain theo hệ điều hành của máy build
case "$(uname -s)" in
  Linux)  HOST_TAG="linux-x86_64" ;;
  Darwin) HOST_TAG="darwin-x86_64" ;;
  *) echo "LỖI: hệ điều hành không hỗ trợ: $(uname -s)" >&2; exit 1 ;;
esac
TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/$HOST_TAG"
CLANG="$TOOLCHAIN/bin/aarch64-linux-android26-clang"
AR="$TOOLCHAIN/bin/llvm-ar"
if [ ! -x "$CLANG" ]; then
  echo "LỖI: không thấy $CLANG" >&2
  exit 1
fi

WORK="${TINYASR_WORKDIR:-$PWD/.tinyasr-upstream}"
# Luôn clone mới: cache CI có thể khôi phục thư mục dở dang làm git lỗi 128.
rm -rf "$WORK"
# Clone nông + sparse: chỉ cần src/ + include/ + Cargo.toml,
# tránh tải toàn bộ model trong repo upstream (rất nặng).
git clone --depth 1 --filter=blob:none --sparse \
  https://github.com/dkaraush/tinyasr.git "$WORK"
cd "$WORK"
git sparse-checkout set src include
git fetch --depth 1 origin "$TINYASR_COMMIT"
git checkout --detach "$TINYASR_COMMIT"
echo "TinyASR upstream commit: $(git rev-parse HEAD)"

export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CLANG"
export CC_aarch64_linux_android="$CLANG"
export AR_aarch64_linux_android="$AR"
# Căn trang 16 KB cho thư viện tĩnh khi liên kết vào .so
export RUSTFLAGS="${RUSTFLAGS:-} -C link-arg=-Wl,-z,max-page-size=16384"

cargo build --release --features c-api --target aarch64-linux-android

LIB="target/aarch64-linux-android/release/libtinyasr.a"
if [ ! -f "$LIB" ]; then
  echo "LỖI: không thấy $LIB sau khi build." >&2
  exit 1
fi

cd - >/dev/null
mkdir -p app/src/main/cpp/prebuilt/arm64-v8a app/src/main/cpp/include
cp "$WORK/$LIB" app/src/main/cpp/prebuilt/arm64-v8a/libtinyasr.a
cp "$WORK/include/tinyasr.h" app/src/main/cpp/include/tinyasr.h
cp "$WORK/include/tinylid.h" app/src/main/cpp/include/tinylid.h
echo "Đã chép libtinyasr.a + header vào app/src/main/cpp/"
ls -lh app/src/main/cpp/prebuilt/arm64-v8a/libtinyasr.a
