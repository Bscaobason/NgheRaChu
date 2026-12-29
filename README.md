# NgheRaChữ

App Android chuyển **video và audio tiếng Anh / tiếng Việt thành văn bản**,
chạy trên máy bằng [TinyASR](https://github.com/dkaraush/tinyasr)
của Telegram. Model Anh–Việt **nhúng sẵn trong APK**: cài xong nhận dạng
offline ngay, âm thanh và văn bản không rời khỏi điện thoại. Mạng chỉ dùng
khi dán link để tải nội dung, hoặc kiểm tra/tải bản cập nhật.
Mã nguồn: https://github.com/Bscaobason/NgheRaChu

## Tính năng (bản 1.0.0)

- **Chọn file** video/audio từ máy (MP4, MKV, MOV, WebM, MP3, M4A, AAC,
  OGG, Opus, WAV, FLAC… tùy bộ giải mã của máy), hoặc **chia sẻ file** từ
  Telegram/Files sang NgheRaChữ. App chỉ tách luồng tiếng, xử lý theo đoạn
  nên file dài không tốn RAM; có tiến độ %, hủy được, chạy nền kèm thông báo.
- **Ngôn ngữ:** Tự động (tinylid nhận diện Anh/Việt từ đoạn đầu) |
  Tiếng Việt | English.
- **Ghi trực tiếp** bằng micro, chữ hiện dần trong lúc nói, dừng thì lưu
  vào lịch sử.
- **Kết quả** có mốc thời gian từng đoạn; sao chép, chia sẻ, xuất **TXT**
  và phụ đề **SRT**.
- **Dán link video/audio**: YouTube (kể cả Shorts, live đã kết thúc),
  SoundCloud, PeerTube, Bandcamp qua
  [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor)
  (chỉ lấy luồng tiếng, không cần tài khoản/API key), hoặc link file media
  trực tiếp (.mp4/.mp3/.m4a/.ogg/.wav…). Cũng nhận link chia sẻ dạng text
  từ app khác (Share → NgheRaChữ). App hiện tiêu đề/kênh/thời lượng/ảnh bìa
  để kiểm tra trước khi tải. Chưa hỗ trợ Facebook/TikTok/Instagram.
  Chỉ dùng với nội dung anh/chị có quyền sử dụng.
- **Lịch sử** lưu ngay trên máy: mở lại, xóa từng mục, mở link gốc.
- **Cài đặt đầy đủ**: ngôn ngữ mặc định, chất lượng/beam, hiện mốc thời
  gian, tự kiểm tra cập nhật, chỉ tải link khi Wi-Fi, giữ/xóa file tạm,
  quản lý model và lịch sử, quyền micro. Màn **Giới thiệu** ghi rõ nguồn
  và giấy phép.
- **Cập nhật trong app**: kiểm tra GitHub Release mới nhất của
  `Bscaobason/NgheRaChu`, tải APK, kiểm tra dung lượng/chữ ký rồi mở trình
  cài đặt hệ thống; ký cùng khóa nên cài đè giữ nguyên lịch sử.
- Giao diện tiếng Việt kiểu iOS (tab bar bo góc, thẻ bo tròn), sáng/tối theo
  hệ thống. Chỉ máy **arm64-v8a**, Android 8.0 (API 26) trở lên.

## Cài đặt

Tải `NgheRaChu-1.0.0.apk` (khoảng 75–85 MB do nhúng hai model) và cài trực
tiếp. Lần dùng đầu tiên app giải nén model vào bộ nhớ trong, mất vài giây.
Các bản sau ký cùng khóa nên cài đè được, không cần gỡ app và không mất
lịch sử.

## Giới hạn cần biết

- **Một lượt chỉ một ngôn ngữ.** File trộn Anh–Việt liên tục sẽ được nhận
  dạng theo ngôn ngữ chính (chọn Tự động) hoặc ngôn ngữ anh/chị chọn tay;
  đoạn ngôn ngữ còn lại có thể sai nhiều. Thuật ngữ chuyên ngành, tên riêng
  và số liệu cũng dễ sai hơn lời nói thông thường.
- Độ chính xác phụ thuộc chất lượng tiếng: ồn, vang, nhiều người nói chồng
  nhau đều làm giảm kết quả. App chưa tách người nói.
- Một số container/codec hiếm (ví dụ tiếng DTS/AC3 trong MKV) máy có thể
  không giải mã được; app sẽ báo rõ, khi đó hãy chuyển file sang MP4/M4A
  (AAC), MP3, WAV hoặc OGG.
- Ghi trực tiếp bản đầu hiện chữ theo đoạn vài giây (bản nháp) rồi chốt khi
  có khoảng lặng, chưa mượt như phụ đề trực tiếp từng từ.
- Tính năng link cần Internet. Video riêng tư, giới hạn tuổi/cần đăng nhập,
  đang livestream, chặn khu vực hoặc trả phí sẽ báo lỗi rõ ràng. YouTube
  thỉnh thoảng đổi cách truy cập; khi đó cần cập nhật app (NewPipeExtractor
  mới) mới lấy link tiếp được.

## Riêng tư

- Không tài khoản, không máy chủ nhận dạng. Quyền `INTERNET` chỉ dùng cho
  hai việc: tải nội dung từ link người dùng dán/chia sẻ, và kiểm tra/tải
  bản cập nhật từ GitHub Release khi người dùng bấm hoặc bật tự kiểm tra
  trong Cài đặt.
- Âm thanh ghi trực tiếp, file trên máy và văn bản kết quả không rời khỏi
  điện thoại. File gốc không bị sửa; lịch sử chỉ nằm trong bộ nhớ riêng của app.
- Xóa app là xóa luôn lịch sử.

## Build từ mã nguồn

Model và thư viện native không nằm trong repo; CI (GitHub Actions,
`.github/workflows/build.yml`) sẽ:

1. Clone TinyASR upstream đúng commit đã ghim, build `libtinyasr.a` cho
   `aarch64-linux-android` (`scripts/build-native.sh`).
2. Tải model `vi`, `en-ru-uk`, `silero_vad`, `tinylid` từ Hugging Face
   `TelegramMessenger/TinyASR` vào assets (`scripts/fetch-models.sh`).
3. Chạy unit test, build APK release, kiểm chứng APK đủ model + arm64 +
   quyền đúng thiết kế + mã nguồn không có endpoint lạ ngoài GitHub cập
   nhật (`scripts/verify-apk.sh`).

Ký bản phát hành để cài đè: đặt GitHub Secrets `ANDROID_KEYSTORE_B64_1` +
`ANDROID_KEYSTORE_B64_2` (keystore mã hóa base64, chia hai nửa để tránh bị
cắt khi nhập qua trình duyệt), `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`,
`ANDROID_KEY_PASSWORD`. **Thiếu secrets thì CI dừng build release** để tránh
ký sai khóa ngay từ bản đầu. **Không bao giờ commit keystore/mật khẩu vào repo.**

Chữ ký C API đã dựa vào và các điểm chưa kiểm chứng: xem
[`docs/API-NOTES.md`](docs/API-NOTES.md).

## Giấy phép

NgheRaChữ phát hành theo **GPL-3.0-or-later** (xem `LICENSE`, `NOTICE`).
Theo GPL-3.0; TinyASR và model theo GPL-3.0-or-later; Silero VAD theo MIT;
NewPipeExtractor theo GPL-3.0.
