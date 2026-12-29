#!/usr/bin/env bash
# Tải model TinyASR từ Hugging Face (TelegramMessenger/TinyASR) vào assets.
# Model không commit vào repo; CI chạy script này trước khi build APK.
set -euo pipefail

cd "$(dirname "$0")/.."
DEST="app/src/main/assets/models"
mkdir -p "$DEST"
BASE="https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models"

# tên file : dung lượng tối thiểu (byte) để phát hiện tải hỏng/thiếu
MODELS=(
  "vi.tzf.gz:30000000"
  "en-ru-uk.tzf.gz:28000000"
  "silero_vad.onnx.gz:500000"
  "tinylid.bin.gz:3000000"
)

for entry in "${MODELS[@]}"; do
  file="${entry%%:*}"
  min_bytes="${entry##*:}"
  target="$DEST/${file%.gz}.gzipdata"
  if [ -f "$target" ]; then
    size="$(stat -c%s "$target" 2>/dev/null || stat -f%z "$target")"
    if [ "$size" -ge "$min_bytes" ] && gzip -t "$target" 2>/dev/null; then
      echo "Đã có $file ($size byte), bỏ qua."
      continue
    fi
    echo "$file hiện có không đạt ($size byte), tải lại."
  fi
  echo "Tải $file ..."
  curl -fL --retry 3 --retry-delay 5 -o "$target.tmp" "$BASE/$file"
  size="$(stat -c%s "$target.tmp" 2>/dev/null || stat -f%z "$target.tmp")"
  if [ "$size" -lt "$min_bytes" ]; then
    echo "LỖI: $file chỉ có $size byte, cần tối thiểu $min_bytes byte." >&2
    rm -f "$target.tmp"
    exit 1
  fi
  if ! gzip -t "$target.tmp"; then
    echo "LỖI: $file không phải gzip hợp lệ." >&2
    rm -f "$target.tmp"
    exit 1
  fi
  mv "$target.tmp" "$target"
  echo "Xong $file ($size byte)."
done

echo "Tất cả model đã sẵn sàng trong $DEST:"
ls -lh "$DEST"
