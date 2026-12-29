#!/usr/bin/env bash
# Kiểm chứng APK: đủ model nhúng sẵn, có thư viện arm64, đúng tên/phiên bản,
# có quyền INTERNET (cập nhật, tải link người dùng dán, dịch Gemini khi
# người dùng tự chọn bằng API key riêng) và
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
for required in \
  "assets/models/vi.tzf.gzipdata" \
  "assets/models/en-ru-uk.tzf.gzipdata" \
  "assets/models/silero_vad.onnx.gzipdata" \
  "assets/models/tinylid.bin.gzipdata" \
  "lib/arm64-v8a/libngherachu.so"; do
  if ! echo "$LISTING" | grep -q "$required"; then
    echo "LỖI: APK thiếu $required" >&2
    fail=1
  fi
done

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
# URL cứng trong code chỉ được phép là GitHub cập nhật/mã nguồn và
# endpoint Gemini (chỉ gọi khi người dùng chọn dịch Gemini + nhập key).
# Link YouTube/media là do người dùng dán, không hard-code endpoint theo dõi nào.
if [ -d app/src/main/java ]; then
  URLS="$(grep -RhoE 'https?://[A-Za-z0-9._~:/?#@!$&()*+,;=%-]+' app/src/main/java || true)"
  echo "$URLS" | sort -u || true
  BAD_URLS="$(echo "$URLS" | grep -vE '^https://(api\.github\.com/repos/Bscaobason/NgheRaChu|github\.com/Bscaobason/NgheRaChu|generativelanguage\.googleapis\.com/v1beta/models/)' || true)"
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
echo "APK đạt kiểm chứng: đủ model, arm64, quyền và endpoint đúng thiết kế."
ls -lh "$APK"
