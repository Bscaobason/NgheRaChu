# Ghi chú TinyASR C API đã dựa vào

Upstream: `dkaraush/tinyasr`, commit ghim
**`8bdecc4d2bdd3eb53f3c7961372f8b102ea86dd0`**
(kiểm chứng là commit đầu `main` ngày 29/12/2026 qua trang GitHub của repo).
CI clone đúng commit này, build `cargo build --release --features c-api
--target aarch64-linux-android`, chép `libtinyasr.a` + `include/tinyasr.h` +
`include/tinylid.h` vào cây nguồn. Header không commit vào repo này.

## Chữ ký hàm đã dùng (cpp/tinyasr_jni.cpp)

Từ `include/tinyasr.h` (đối chiếu qua tài liệu/harness công khai viết theo
header ở commit gần nhất trước đó; API chưa có bản phát hành ổn định nên khi
đổi commit ghim phải rà lại):

```c
typedef struct tinyasr_models tinyasr_models;
typedef struct tinyasr_file tinyasr_file;

// Nạp model .tzf (đã giải nén, không phải .tzf.gz) + silero_vad.onnx.
// Lỗi: trả NULL, thông điệp ghi vào err.
tinyasr_models *tinyasr_load_file(const char *model_path, const char *vad_path,
                                  char *err, size_t err_len);
void tinyasr_free(tinyasr_models *models);

// Số luồng tính toán; gọi khi model không đang chạy. Kết quả như nhau
// bất kể số luồng.
void tinyasr_set_threads(tinyasr_models *models, uint32_t threads);

// Mở lượt nhận dạng file cho ĐÚNG MỘT ngôn ngữ ("vi", "en").
// beam = 0: mặc định upstream (4); beam = 1: greedy, nhanh hơn.
tinyasr_file *tinyasr_file_new(tinyasr_models *models, const char *lang,
                               int beam, char *err, size_t err_len);

// Đẩy PCM float mono 16 kHz trong [-1, 1].
void tinyasr_file_push(tinyasr_file *file, const float *pcm, size_t count);

// Lấy mảng JSON từ đã sẵn sàng: [{"text":"...","start":0.60,"end":0.96}, ...]
// NULL nghĩa là cần thêm âm thanh. Chuỗi thuộc về đối tượng, chỉ hợp lệ tới
// lần gọi kế tiếp trên cùng đối tượng -> phải sao chép ngay.
const char *tinyasr_file_next(tinyasr_file *file);

void tinyasr_file_finish(tinyasr_file *file);
void tinyasr_file_free(tinyasr_file *file);
```

Từ `include/tinylid.h`:

```c
typedef struct TinylidModel TinylidModel;  // tên kiểu theo harness công khai

TinylidModel *tinylid_load(const unsigned char *bytes, size_t len);
void tinylid_set_vad(TinylidModel *lid, const unsigned char *vad_bytes, size_t vad_len);
void tinylid_set_threads(TinylidModel *lid, int threads);

// candidates: danh sách mã ngôn ngữ cách nhau bằng dấu phẩy, vd "vi,en".
// Trả 1 nếu nhận diện được, ghi mã ngôn ngữ + xác suất.
int tinylid_detect(TinylidModel *lid, const float *pcm, size_t count,
                   const char *candidates, char *lang_out, size_t lang_len,
                   float *probability_out);
```

## Điều chưa kiểm chứng / quyết định thiết kế

- **Session API cho ghi trực tiếp** (`tinyasr_session_new(models, lang, clock,
  beam, low_cpu, err, err_len)`, `tinyasr_session_push`,
  `tinyasr_session_finish`): tài liệu công khai chỉ nêu tên tham số, chưa rõ
  kiểu chính xác của `clock` (hàm đồng hồ) và định dạng JSON sự kiện ở commit
  ghim. Bản đầu **không dùng session API**; ghi trực tiếp dùng file API theo
  đoạn ~15–60 giây, cắt ở khoảng lặng, bản nháp chạy beam=1 mỗi ~4 giây.
  Khi có điều kiện đọc header trực tiếp trên CI/máy dev, có thể chuyển sang
  session API để chữ hiện mượt hơn.
- **Hàm giải phóng tinylid**: chưa kiểm chứng được tên qua tài liệu công
  khai, nên model tinylid (và model ASR mỗi ngôn ngữ) được giữ theo kiểu
  singleton suốt vòng đời tiến trình, nạp một lần. Bộ đệm byte của tinylid/VAD
  cũng được giữ lại phòng trường hợp upstream mượn con trỏ.
- **tinypar** (chia đoạn văn, ~700 KB): tùy chọn, bản đầu không nhúng;
  app tự gom từ thành đoạn theo câu/khoảng lặng/mốc thời gian.
- Trường `join` trong JSON từ (viết liền không dấu cách) được đọc nếu có,
  không có thì mặc định false.
- Model file API giữ cửa sổ trượt khoảng 2–3 MiB nên file dài nhiều giờ
  vẫn xử lý theo luồng được, miễn phía app cũng đẩy PCM theo đoạn.

## NewPipeExtractor (tính năng dán link)

Kiểm chứng qua web ngày 29/12/2026: bản ổn định mới nhất
**v0.27.2** (phát hành 19/12/2026), tọa độ JitPack
`com.github.teamnewpipe:NewPipeExtractor:v0.27.2`, giấy phép GPL-3.0.
Android `minSdk < 33` cần core library desugaring
(`com.android.tools:desugar_jdk_libs_nio:2.1.5`) — đã bật trong Gradle.
API đã dựa vào (javadoc chính thức v0.27.2):

```kotlin
NewPipe.init(downloader)                       // Downloader tự cài bằng HttpURLConnection
val service = NewPipe.getServiceByUrl(url)     // YouTube/SoundCloud/PeerTube/Bandcamp/…
val info = StreamInfo.getInfo(service, url)    // throws IOException, ExtractionException
info.name; info.uploaderName; info.duration    // giây
info.thumbnails                                // List<Image>, image.url
info.streamType                                // LIVE_STREAM/AUDIO_LIVE_STREAM = đang live
info.audioStreams                              // List<AudioStream>
stream.isUrl; stream.content                   // URL luồng audio-only
stream.format                                  // MediaFormat: M4A/MP3/OGG/OPUS/WEBMA…
stream.averageBitrate                          // kbps, -1 = chưa rõ
stream.deliveryMethod                          // chỉ lấy PROGRESSIVE_HTTP để tải thẳng
```

`Downloader.execute(Request): Response`; `Request.httpMethod()/url()/
headers()/dataToSend()`; `Response(code, message, headers, body, latestUrl)`.
Ngoại lệ đã map sang tiếng Việt: `PrivateContentException`,
`AgeRestrictedContentException`, `GeographicRestrictionException`,
`UnsupportedContentInCountryException`, `PaidContentException`,
`ContentNotAvailableException`.

Chưa kiểm chứng trên máy thật: lấy link YouTube thật (YouTube có thể yêu cầu
xác minh bot tùy mạng/IP), tải luồng googlevideo theo đoạn Range, và các
instance PeerTube lạ. Phần này chỉ xác nhận được sau khi build APK và thử
trên điện thoại của anh Sơn.

## Cập nhật trong app

- API công khai, không token:
  `GET https://api.github.com/repos/Bscaobason/NgheRaChu/releases/latest`
- Chọn asset `NgheRaChu-*.apk`, so `tag_name` (vX.Y.Z) với versionName hiện tại.
- Tải về `cacheDir/updates`, kiểm tra dung lượng đúng asset, đúng package,
  phiên bản mới hơn và **cùng chứng chỉ ký** với bản đang cài, rồi mở trình
  cài đặt hệ thống qua ContentProvider tự viết (`ApkFileProvider`).

## Dịch + lồng tiếng (1.1.0)

- ML Kit Translate `com.google.mlkit:translate:17.0.3` (kiểm chứng
  29/12/2026 theo tài liệu ML Kit): `Translation.getClient(TranslatorOptions)`,
  `downloadModelIfNeeded(DownloadConditions)`, `translate(text)` trả
  `Task<String>`, chờ bằng `Tasks.await`. Model tải lần đầu qua Play
  services; chưa kiểm chứng trên máy thật (Honor Magic V3 có Google
  services hay không, giọng/model tải được không).
- Gemini REST: `POST https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:generateContent`,
  header `x-goog-api-key`, `generationConfig.responseMimeType=application/json`,
  đọc `candidates[0].content.parts[].text`. Dịch theo lô, bắt buộc trả
  mảng JSON đúng số đoạn; parse bằng parser thuần trong TranslateLogic.
  API key lưu mã hóa AES-GCM bằng Android Keystore (SecureKeyStore).
- TTS: `TextToSpeech.synthesizeToFile(text, Bundle, File, utteranceId)` +
  `UtteranceProgressListener`; WAV PCM16/8 đọc thủ công, resample 22050 Hz.
  Chưa kiểm chứng giọng tiếng Việt trên máy thật.
- Ghép video: luồng hình H264 (MPEG_4) từ `StreamInfo.videoOnlyStreams`
  (fallback `videoStreams`), cao nhất ≤720p; AAC encode MediaCodec,
  mux MP4 MediaMuxer copy video track. VP9/AV1 bị từ chối rõ ràng.
  Xuất Downloads/NgheRaChu qua MediaStore (API 29+).
