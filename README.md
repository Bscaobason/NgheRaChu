# NgheRaChữ

App Android chuyển **video và audio tiếng Anh / tiếng Việt thành văn bản**,
chạy trên máy bằng [TinyASR](https://github.com/dkaraush/tinyasr)
của Telegram. Từ bản 1.2.0 model Anh–Việt **không nhúng trong APK** để app
nhẹ: lần đầu người dùng chọn tải model tiếng Việt / English / cả hai
(khoảng 37/33 MB, VAD + nhận diện ngôn ngữ tự kèm), tải xong nhận dạng
offline, âm thanh và văn bản không rời khỏi điện thoại. Cập nhật từ bản
cũ thì model đã có sẵn trên máy được dùng luôn, không tải lại. Mạng còn
dùng khi dán link để tải nội dung, hoặc kiểm tra/tải bản cập nhật.
Mã nguồn: https://github.com/Bscaobason/NgheRaChu

## Tính năng (bản 1.3.0)

- **Chọn file** video/audio từ máy (MP4, MKV, MOV, WebM, MP3, M4A, AAC,
  OGG, Opus, WAV, FLAC… tùy bộ giải mã của máy), hoặc **chia sẻ file** từ
  Telegram/Files sang NgheRaChữ. App chỉ tách luồng tiếng, xử lý theo đoạn
  nên file dài không tốn RAM; có tiến độ %, hủy được, chạy nền kèm thông báo.
- **Ngôn ngữ:** Tự động (tinylid nhận diện Anh/Việt từ đoạn đầu) |
  Tiếng Việt | English.
- **Ghi trực tiếp** bằng micro, chữ hiện dần trong lúc nói, dừng thì lưu
  vào lịch sử.
- **Kết quả** có mốc thời gian từng đoạn, bật/tắt ngay trên thẻ kết quả
  (đồng bộ với Cài đặt); tắt thì sao chép, chia sẻ, xuất **TXT** cũng
  không mốc, xuất phụ đề **SRT** luôn giữ mốc theo chuẩn phụ đề.
  Nội dung dài có **con trỏ kéo nhanh** cạnh phải: kéo để nhảy nhanh,
  bong bóng hiện mốc thời gian + phần trăm, thả tay tự mờ.
- **Dịch Anh ↔ Việt** từng đoạn, chuyển đổi trong Cài đặt:
  **Offline ML Kit** (dịch trên máy, lần đầu cần mạng tải model khoảng
  30 MB) hoặc **Gemini 3.5 Flash-Lite** bằng API key riêng (tự chuyển
  3.1 Flash-Lite nếu tài khoản chưa được cấp model 3.5; lưu được **nhiều
  API key**, key hết hạn mức/không hợp lệ app tự chuyển sang key khác
  (mỗi key chỉ thử một lần trong một lượt dịch, key lỗi bị bỏ qua luôn)
  và nhớ key dùng được gần nhất; key lưu mã hóa Android Keystore, chỉ hiện
  4 ký tự cuối; văn bản đoạn được gửi lên Google để dịch, dịch hay hơn và
  hiểu thuật ngữ). Hạn mức Gemini tính theo dự án Google: nhiều key cùng
  một dự án vẫn chung hạn mức. Xuất **SRT bản dịch** và **SRT song ngữ**.
- **Tạo video**: từ kết quả link YouTube hoặc file video, app tải luồng
  hình H264 theo **chất lượng chọn trong Cài đặt
  (360p/480p/720p/1080p/Cao nhất**, mặc định 720p; file local giữ nguyên),
  ghép tiếng vào video không nén lại hình, xuất **MP4 + SRT song ngữ**
  vào `Downloads/NgheRaChu`. **Âm thanh chọn trong Cài đặt → Dịch &
  lồng tiếng**: **Lồng tiếng** (đọc bản dịch bằng giọng đã chọn, tự
  chỉnh tốc độ theo từng đoạn; chọn giữ tiếng gốc nhỏ ở nền khoảng 15%
  hoặc thay hẳn), **Tiếng gốc** (giữ nguyên tiếng gốc, không TTS, chỉ
  ghép phụ đề — nút đổi thành “Tạo video phụ đề”), hoặc **Cả hai track**
  (MP4 chứa track lồng tiếng mặc định + track tiếng gốc thứ hai, chọn
  được khi xem trong VLC/MX Player; một số trình phát mặc định chỉ phát
  track đầu tiên). Tiếng gốc AAC được copy nguyên trạng, codec khác
  được chuyển sang AAC.
- **Xem trực tiếp** trong app từ thẻ kết quả (bản ghi từ link YouTube
  hoặc file local): video phát toàn màn hình ngang, phụ đề
  song ngữ/bản dịch/gốc/tắt đè lên hình, tiếng chuyển giữa **Tiếng
  lồng / Tiếng gốc / Lồng + gốc nhỏ** (tiếng gốc hạ còn khoảng 15%),
  tua và tốc độ phát 0,75×–2×, gập/mở máy giữ vị trí. Tiếng lồng tổng
  hợp theo đoạn bằng giọng đã chọn (hệ thống/Piper, kể cả giọng nhập),
  lưu đệm trên máy và phát đồng bộ mốc đoạn — không cần ghép/xuất MP4
  mới xem được; xuất SRT/MP4 vẫn giữ nguyên. Lưu ý: xem link cần mạng
  (video phát trực tiếp, chất lượng theo Cài đặt), phải nhận dạng xong
  trước và dịch xong mới có tiếng lồng — app không dịch thời gian thực.
- **Giọng đọc** chọn riêng cho tiếng Việt đích và English đích trong
  Cài đặt → Dịch & lồng tiếng → Giọng đọc. Mỗi ngôn ngữ chỉ hiện một
  hàng gọn (giọng đang chọn + Nghe thử + Đổi giọng); bấm **Đổi giọng**
  mở hộp thoại danh sách cuộn được, bấm một giọng là chọn và nghe thử
  luôn. **Giọng hệ thống** (giọng TTS của máy, nhãn kèm mã giọng gốc
  như `vif`/`gft`/`sfg` để phân biệt từng giọng, nam/nữ nếu biết,
  offline/cần mạng; giọng đã chọn biến mất thì dùng mặc định) hoặc
  **Piper ONNX**
  (giọng AI offline qua sherpa-onnx v1.13.8, tải một lần khoảng
  67 MB/giọng, có tiến độ/hủy/xóa, tôn trọng tùy chọn chỉ tải Wi-Fi).
  Giọng Piper: tiếng Việt **Vais1000** nữ miền Bắc (dữ liệu VAIS-1000,
  CC BY 4.0), English **Kristin** nữ Mỹ (LibriVox, public domain) và
  **John** nam Mỹ (CC0). Tốc độ đọc tự khớp mốc thời gian từng đoạn.
  Mục **Giọng Piper của anh** cho nhập thêm giọng Piper riêng: chọn cặp
  file `.onnx` + `.onnx.json` trên máy (đặt tên hiển thị, trùng tên hỏi
  ghi đè/đổi tên), hoặc dán link thư mục/file Google Drive công khai để
  app liệt kê các cặp giọng và tải từng giọng (tiến độ/hủy, tôn trọng
  chỉ-tải-Wi-Fi). Giọng nhập dùng dữ liệu phát âm dùng chung của giọng
  chuẩn đã tải; người dùng tự chịu trách nhiệm về quyền sử dụng giọng
  mình nhập. Giọng nhập được app tự đóng metadata sherpa vào file
  `.onnx` (giọng Piper thô thiếu metadata làm sherpa-onnx thoát ở
  native) và kiểm tra hợp lệ trước khi mở, lỗi hiện thông báo rõ
  thay vì văng app; **Nhật ký lỗi giọng đọc** trong Cài đặt ghi giai
  đoạn mở/tạo tiếng gần nhất để chẩn đoán.
- **Phụ đề mềm (softsub)**: chọn Không ghép / Phụ đề bản dịch / Phụ đề
  song ngữ / Phụ đề gốc trong Cài đặt. Phụ đề là track chữ `tx3g`
  tắt/bật được trong video xuất ra, **không hardsub**. VLC và MX Player
  đọc được; một số trình phát mặc định của máy/TV có thể bỏ qua track
  phụ đề MP4 — file SRT rời vẫn được xuất kèm.
- **Dán link video/audio**: YouTube (kể cả Shorts, live đã kết thúc),
  SoundCloud, PeerTube, Bandcamp qua
  [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor)
  (chỉ lấy luồng tiếng, không cần tài khoản/API key), hoặc link file media
  trực tiếp (.mp4/.mp3/.m4a/.ogg/.wav…). Cũng nhận link chia sẻ dạng text
  từ app khác (Share → NgheRaChữ). App hiện tiêu đề/kênh/thời lượng/ảnh bìa
  để kiểm tra trước khi tải. Chưa hỗ trợ Facebook/TikTok/Instagram.
  Chỉ dùng với nội dung anh/chị có quyền sử dụng.
- **Lịch sử** lưu ngay trên máy: mở lại, xóa từng mục, mở link gốc
  (chỉ hiện khi bản ghi thật sự có link). Nút **Xóa bản ghi** ngay trên
  thẻ kết quả để xóa luôn, không cần vào Lịch sử.
- **Cài đặt đầy đủ**: chất lượng/beam, hiện mốc thời (ngôn ngữ chọn ở
  thanh đầu màn hình, app nhớ lựa chọn cho lần mở sau),
  gian, tự kiểm tra cập nhật, chỉ tải khi Wi-Fi (link + model), giữ/xóa
  file tạm, quản lý model (tải thêm/xóa từng ngôn ngữ) và lịch sử,
  quyền micro. Màn **Giới thiệu** ghi rõ nguồn
  và giấy phép.
- **Cập nhật trong app**: kiểm tra GitHub Release mới nhất của
  `Bscaobason/NgheRaChu`, tải APK, kiểm tra dung lượng/chữ ký rồi mở trình
  cài đặt hệ thống; ký cùng khóa nên cài đè giữ nguyên lịch sử.
- Giao diện tiếng Việt kiểu iOS (tab bar bo góc, thẻ bo tròn), sáng/tối theo
  hệ thống. Chỉ máy **arm64-v8a**, Android 8.0 (API 26) trở lên.

## Cài đặt

Tải `NgheRaChu-1.2.0.apk` (nhẹ, khoảng 15–25 MB vì không nhúng model) và
cài trực tiếp. Lần đầu mở app, bấm tải model tiếng Việt / English / cả hai
trong Cài đặt → Model nhận dạng (cần mạng; bật “Chỉ tải khi có Wi-Fi” trong Cài
đặt nếu muốn tránh dữ liệu di động).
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

- Không tài khoản, không máy chủ nhận dạng. Quyền `INTERNET` dùng cho:
  tải model nhận dạng lần đầu từ Hugging Face `TelegramMessenger/TinyASR`,
  tải nội dung từ link người dùng dán/chia sẻ, kiểm tra/tải bản cập nhật
  từ GitHub Release, tải model dịch ML Kit lần đầu, và — chỉ khi người
  dùng tự chọn dịch Gemini — gửi văn bản đoạn lên Google bằng API key
  riêng của người dùng.
- Âm thanh ghi trực tiếp và file trên máy không rời khỏi điện thoại.
  Dịch ML Kit chạy offline trên máy. Các API key Gemini lưu mã hóa bằng
  Android Keystore, không ghi log, không hiện đầy đủ. File gốc không bị sửa; lịch sử chỉ
  nằm trong bộ nhớ riêng của app.
- Xóa app là xóa luôn lịch sử.

## Build từ mã nguồn

Model và thư viện native không nằm trong repo; CI (GitHub Actions,
`.github/workflows/build.yml`) sẽ:

1. Clone TinyASR upstream đúng commit đã ghim, build `libtinyasr.a` cho
   `aarch64-linux-android` (`scripts/build-native.sh`).
2. Chạy unit test, build APK release, kiểm chứng APK **không chứa model**
   (app tải lần đầu từ Hugging Face `TelegramMessenger/TinyASR`), đủ arm64,
   quyền đúng thiết kế + mã nguồn không có endpoint lạ ngoài GitHub cập
   nhật, endpoint Gemini và kho model Hugging Face (`scripts/verify-apk.sh`).

Ký bản phát hành để cài đè: đặt GitHub Secrets `ANDROID_KEYSTORE_B64_1` …
`ANDROID_KEYSTORE_B64_8` (keystore mã hóa base64, chia 8 phần để tránh bị
cắt/hỏng khi nhập qua trình duyệt), `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`,
`ANDROID_KEY_PASSWORD`. **Thiếu secrets thì CI dừng build release** để tránh
ký sai khóa ngay từ bản đầu. **Không bao giờ commit keystore/mật khẩu vào repo.**

Chữ ký C API đã dựa vào và các điểm chưa kiểm chứng: xem
[`docs/API-NOTES.md`](docs/API-NOTES.md).

## Giấy phép

NgheRaChữ phát hành theo **GPL-3.0-or-later** (xem `LICENSE`, `NOTICE`).
Theo GPL-3.0; TinyASR và model theo GPL-3.0-or-later; Silero VAD theo MIT;
NewPipeExtractor theo GPL-3.0.

- Model dịch offline ML Kit (vi ↔ en) quản lý trong Cài đặt → Dịch & lồng tiếng: xem trạng thái, tải trước bằng Wi-Fi, xóa; bấm Dịch khi chưa có model sẽ được dẫn tải ngay.
