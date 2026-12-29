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
- Gemini REST (1.3.1): `POST https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent`;
  lỗi 404 truy cập model (tài khoản chưa được cấp) thì tự thử lại
  `gemini-3.1-flash-lite` và nhớ model cho các lô sau trong cùng lượt dịch
  (logic thuần `GeminiModelLogic`). Không đặt temperature/topK/topP vì
  Gemini 3.5 không hỗ trợ giá trị tùy chỉnh. Header `x-goog-api-key`,
  `generationConfig.responseMimeType=application/json`,
  đọc `candidates[0].content.parts[].text`. Dịch theo lô, bắt buộc trả
  mảng JSON đúng số đoạn; parse bằng parser thuần trong TranslateLogic.
  Nhiều API key lưu mã hóa AES-GCM bằng Android Keystore (SecureKeyStore,
  key đơn của bản cũ tự chuyển thành key đầu danh sách); dịch bắt đầu từ
  key dùng được gần nhất, lỗi 429/400/401/403 tự chuyển key tiếp theo
  (logic thuần `GeminiKeyLogic`); mỗi key chỉ thử một lần trong một lượt
  dịch — key đã lỗi bị bỏ qua hẳn cho các lô còn lại, hết key chưa thử
  thì báo lỗi, không quay vòng. Lỗi 404 model chuyển model dự phòng với
  cùng key (không tính key lỗi), cả hai model đều 404 thì key đó cũng
  bị bỏ qua luôn; lỗi mạng/5xx không xoay key. Hạn mức tính theo dự án
  Google, nhiều key cùng dự án vẫn chung hạn mức.
- TTS: `TextToSpeech.synthesizeToFile(text, Bundle, File, utteranceId)` +
  `UtteranceProgressListener`; WAV PCM16/8 đọc thủ công, resample 22050 Hz.
  Chưa kiểm chứng giọng tiếng Việt trên máy thật.
- Ghép video: luồng hình H264 (MPEG_4) từ `StreamInfo.videoOnlyStreams`
  (fallback `videoStreams`), cao nhất ≤720p; AAC encode MediaCodec,
  mux MP4 MediaMuxer copy video track. VP9/AV1 bị từ chối rõ ràng.
  Xuất Downloads/NgheRaChu qua MediaStore (API 29+).


## Model tải lần đầu + chất lượng video + phụ đề mềm (1.2.0)

- APK không nhúng model nữa. App tải `vi.tzf.gz`, `en-ru-uk.tzf.gz`,
  `silero_vad.onnx.gz`, `tinylid.bin.gz` từ
  `https://huggingface.co/TelegramMessenger/TinyASR/resolve/main/models/`
  (theo chuyển hướng tới CDN), kiểm dung lượng tối thiểu + gzip, giải nén
  vào `filesDir/models`. Model đã giải nén từ bản ≤1.1.0 được nhận luôn
  theo dung lượng tối thiểu, không tải lại. Chưa kiểm chứng trên máy thật:
  tốc độ/độ ổn định tải từ Hugging Face trên mạng của người dùng.
- Chất lượng video lồng tiếng: chọn luồng H264 cao nhất không vượt mức
  cài đặt (360/480/720/1080/Cao nhất); không có mức thấp hơn thì lấy mức
  thấp nhất còn lại và báo chất lượng thực tế.
- Phụ đề mềm: MediaMuxer không hỗ trợ track phụ đề nên `Mp4SoftSub.kt`
  hậu xử lý hộp MP4, thêm track `tx3g` (mov_text) vào `moov` + `mdat` mới
  ở cuối file, chỉnh `stco`/`co64` khi `moov` nằm trước `mdat`. VLC/MX
  Player tắt/bật được; trình phát mặc định một số máy/TV có thể bỏ qua.
  Chưa kiểm chứng trên máy thật/trình phát thật.
- Âm thanh video (1.2.0): 3 chế độ Lồng tiếng / Tiếng gốc / Cả hai track.
  MediaMuxer hỗ trợ nhiều audio track; sample các track được ghi xen kẽ
  theo mốc thời gian tăng dần. Track lồng tiếng ghi trước (mặc định),
  tiếng gốc thứ hai; đặt `KEY_LANGUAGE` + khóa `title` cho từng track
  (trình phát có thể bỏ qua tên). Tiếng gốc AAC copy sample không
  re-encode; codec khác giải mã PCM rồi mã hóa AAC đủ âm lượng qua
  cùng đường timeline (gain 1.0 thay vì ducking 0.15). Ducking chỉ áp
  dụng chế độ Lồng tiếng đơn. Hậu xử lý tx3g chạy sau mux nên vẫn đúng
  khi có 2 audio track. Chưa kiểm chứng chọn track trên máy thật.
- Giọng đọc (1.2.0): hai nguồn riêng từng ngôn ngữ đích.
  Giọng hệ thống: `TextToSpeech.voices` lọc theo `locale`, chọn bằng
  `tts.voice = voice`; tên đã lưu không còn thì fallback `setLanguage`
  mặc định. Piper ONNX: sherpa-onnx AAR chính thức **v1.13.8**
  (k2-fsa/sherpa-onnx GitHub Release, 10/09/2026; bản 2.x đổi cách đóng
  gói espeak nên chưa dùng). CI tải AAR vào `app/libs` (không commit),
  abiFilters arm64-v8a chỉ đóng gói arm64; APK ước tăng 15–25 MB.
  API Kotlin theo tài liệu chính thức: `OfflineTtsConfig(model =
  OfflineTtsModelConfig(vits = OfflineTtsVitsModelConfig(model, tokens,
  dataDir, lexicon), numThreads, provider))`, `OfflineTts(config)`,
  `generate(text, sid, speed)` trả `GeneratedAudio(samples, sampleRate)`,
  `release()`. Gói giọng tải từ
  `https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-piper-<id>.tar.bz2`
  (vi_VN-vais1000-medium CC BY 4.0 VAIS-1000; en_US-kristin-medium
  public domain LibriVox; en_US-john-medium CC0), giải nén tar.bz2
  bằng commons-compress 1.28.0, chống path traversal, vào
  `filesDir/piper-voices/`. PCM Piper resample về 22050 Hz vào cùng
  pipeline lồng tiếng; speed = hệ số tốc độ khớp mốc thời gian.
  Chưa kiểm chứng trên máy thật: tải/giải nén gói giọng, chất lượng
  đọc tiếng Việt Vais1000, tốc độ tổng hợp trên Honor Magic V3.
- Giọng tự nhập + metadata (1.3.1, sửa văng app 29/12): file `.onnx`
  Piper thô không có `metadata_props` sherpa (`comment=piper`,
  `sample_rate`, `n_speakers`, `voice`, `has_espeak`…); sherpa-onnx
  v1 đọc thiếu khóa là `_Exit(-1)` ở native, try/catch không cứu
  được — nghe thử giọng nhập văng app, giọng chuẩn Vais1000 (đã đóng
  metadata trong gói sherpa) bình thường. App tự đóng metadata vào
  giọng nhập lúc nhập và tự sửa giọng đã nhập ở lần mở đầu tiên
  (duyệt protobuf cấp trên cùng theo luồng, giữ nguyên các trường
  khác), sinh lại `tokens.txt` chỉ ký hiệu một code point, kiểm tra
  model/tokens/`_`/`^`/`$`/espeak-ng-data đủ file lõi/lexicon trước
  khi gọi native, chỉ truyền một trong dataDir/lexicon (dataDir có
  mặt thì sherpa bỏ qua lexicon; dataDir không tồn tại làm native
  thoát). Nhật ký lỗi giọng đọc trong Cài đặt ghi giai đoạn trước
  mỗi lần gọi native.
