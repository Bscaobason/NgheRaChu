#!/usr/bin/env bash
# Kiểm chứng APK: KHÔNG nhúng model (từ 1.2.0 app tải model lần đầu cho
# nhẹ), có thư viện arm64, đúng tên/phiên bản,
# có quyền INTERNET (tải model lần đầu, cập nhật, tải link người dùng dán,
# dịch Gemini khi người dùng tự chọn bằng API key riêng) và
# rà soát mã nguồn không có endpoint lạ ngoài GitHub cập nhật/link người dùng.
# Dùng: scripts/verify-apk.sh <file.apk>
# Cần aapt2 trong PATH hoặc đặt AAPT2=/đường/dẫn/aapt2.
set -euo pipefail

APK="${1:?Cần đường dẫn file APK}"
AAPT2="${AAPT2:-aapt2}"

if [ ! -f "$APK" ]; then
  echo "LỖI: không thấy APK: $APK" >&2
  exit 1
fi

echo "== Danh sách file trong APK (phần quan trọng) =="
LISTING="$(unzip -l "$APK")"
echo "$LISTING" | grep -E "assets/models/|lib/arm64" || true

fail=0
if ! echo "$LISTING" | grep -q "lib/arm64-v8a/libngherachu.so"; then
  echo "LỖI: APK thiếu lib/arm64-v8a/libngherachu.so" >&2
  fail=1
fi
# Giọng Piper ONNX: phải có thư viện sherpa-onnx arm64, không ABI khác.
if ! echo "$LISTING" | grep -q "lib/arm64-v8a/libsherpa-onnx-jni.so"; then
  echo "LỖI: APK thiếu lib/arm64-v8a/libsherpa-onnx-jni.so (giọng Piper)" >&2
  fail=1
fi
if echo "$LISTING" | grep -qE "lib/(armeabi|x86)"; then
  echo "LỖI: APK chứa ABI ngoài arm64-v8a" >&2
  fail=1
fi
# Model phải vắng mặt trong APK (app tải lần đầu từ Hugging Face).
for forbidden in \
  "assets/models/" \
  "vi.tzf" \
  "en-ru-uk.tzf" \
  "silero_vad.onnx" \
  "tinylid.bin" \
  ".gzipdata"; do
  if echo "$LISTING" | grep -q "$forbidden"; then
    echo "LỖI: APK còn chứa model nhúng sẵn ($forbidden), bản 1.2.0 phải nhẹ" >&2
    fail=1
  fi
done
APK_BYTES="$(stat -c%s "$APK" 2>/dev/null || stat -f%z "$APK")"
echo "Dung lượng APK: $APK_BYTES byte"
# Trần 60 MB: bản 1.2.0 không model ước khoảng 18 MB + thư viện
# sherpa-onnx arm64 (giọng Piper) tăng khoảng 15-25 MB + commons-compress.
if [ "$APK_BYTES" -gt 60000000 ]; then
  echo "LỖI: APK nặng hơn 60 MB, nghi còn nhúng model/dữ liệu thừa" >&2
  fail=1
fi

echo "== Quyền của APK =="
PERMISSIONS="$("$AAPT2" dump permissions "$APK")"
echo "$PERMISSIONS"
for permission in \
  "android.permission.INTERNET" \
  "android.permission.REQUEST_INSTALL_PACKAGES" \
  "android.permission.RECORD_AUDIO"; do
  if ! echo "$PERMISSIONS" | grep -q "$permission"; then
    echo "LỖI: APK thiếu quyền $permission" >&2
    fail=1
  fi
done

echo "== Rà endpoint trong mã nguồn app =="
# URL cứng trong code chỉ được phép là GitHub cập nhật/mã nguồn, endpoint
# Gemini (chỉ gọi khi người dùng chọn dịch Gemini + nhập key), kho model
# Hugging Face TelegramMessenger/TinyASR (tải model lần đầu), gói giọng
# Piper sherpa-onnx tts-models (tải giọng lần đầu khi người dùng chọn) và
# Google Drive (chỉ khi người dùng dán link Drive để tải giọng Piper).
# Link YouTube/media là do người dùng dán, không hard-code endpoint theo dõi nào.
if [ -d app/src/main/java ]; then
  URLS="$(grep -RhoE 'https?://[A-Za-z0-9._~:/?#@!$&()*+,;=%-]+' app/src/main/java || true)"
  echo "$URLS" | sort -u || true
  BAD_URLS="$(echo "$URLS" | grep -vE '^https://(api\.github\.com/repos/Bscaobason/NgheRaChu|github\.com/Bscaobason/NgheRaChu|generativelanguage\.googleapis\.com/v1beta/models/|huggingface\.co/TelegramMessenger/TinyASR/resolve/main/models|github\.com/k2-fsa/sherpa-onnx/releases/download/tts-models|drive\.google\.com/|drive\.usercontent\.google\.com/)' || true)"
  if [ -n "$BAD_URLS" ]; then
    echo "LỖI: mã nguồn chứa endpoint ngoài danh sách cho phép:" >&2
    echo "$BAD_URLS" >&2
    fail=1
  fi
fi

echo "== Thông tin gói =="
BADGING="$("$AAPT2" dump badging "$APK" | head -n 5)"
echo "$BADGING"
EXPECTED_VERSION="$(grep -oE 'versionName = "[^"]+"' app/build.gradle.kts 2>/dev/null | head -1 | cut -d'"' -f2)"
if [ -n "$EXPECTED_VERSION" ] && ! echo "$BADGING" | grep -q "versionName='$EXPECTED_VERSION'"; then
  echo "LỖI: versionName không phải $EXPECTED_VERSION" >&2
  fail=1
fi
if ! echo "$BADGING" | grep -q "com.basoncao.ngherachu"; then
  echo "LỖI: package không phải com.basoncao.ngherachu" >&2
  fail=1
fi

if [ "$fail" -ne 0 ]; then
  exit 1
fi
echo "APK đạt kiểm chứng: không nhúng model, arm64, quyền và endpoint đúng thiết kế."
ls -lh "$APK"
