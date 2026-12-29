// Cầu nối JNI của NgheRaChữ tới TinyASR C API (upstream dkaraush/tinyasr).
// Chỉ dùng các hàm đã kiểm chứng chữ ký qua tài liệu/header upstream,
// ghi trong docs/API-NOTES.md. Viết từ đầu cho app này.
//
// Lưu ý vòng đời:
// - Model ASR và model tinylid được Kotlin giữ theo kiểu singleton suốt vòng
//   đời tiến trình (nạp một lần cho mỗi ngôn ngữ), nên không cần giải phóng
//   tinylid (tên hàm free của tinylid chưa kiểm chứng được qua tài liệu).
// - Mỗi lượt nhận dạng file là một tinyasr_file riêng, giải phóng sau khi xong.
// - Chuỗi JSON upstream trả về chỉ hợp lệ tới lần gọi kế tiếp trên cùng đối
//   tượng, nên ở đây sao chép ngay sang std::string.

#include <jni.h>
#include <android/log.h>

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "tinyasr.h"
#include "tinylid.h"

#define LOG_TAG "NgheRaChuNative"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct ModelHandle {
    tinyasr_models* models = nullptr;
    std::mutex mutex;  // một lượt nhận dạng tại một thời điểm trên mỗi model
};

struct FileHandle {
    ModelHandle* owner = nullptr;
    tinyasr_file* file = nullptr;
};

void throwRuntime(JNIEnv* env, const std::string& message) {
    jclass cls = env->FindClass("java/lang/RuntimeException");
    if (cls != nullptr) {
        env->ThrowNew(cls, message.c_str());
    }
}

std::string jstringToUtf8(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(value, chars);
    return out;
}

bool readWholeFile(const std::string& path, std::vector<unsigned char>* out) {
    FILE* f = std::fopen(path.c_str(), "rb");
    if (f == nullptr) return false;
    std::fseek(f, 0, SEEK_END);
    long size = std::ftell(f);
    std::rewind(f);
    if (size <= 0) {
        std::fclose(f);
        return false;
    }
    out->resize(static_cast<size_t>(size));
    size_t read = std::fread(out->data(), 1, out->size(), f);
    std::fclose(f);
    return read == out->size();
}

// Lấy hết JSON đang sẵn sàng của một tinyasr_file, nối bằng '\n'.
std::string drainFileJson(tinyasr_file* file) {
    std::string out;
    const char* json = nullptr;
    while ((json = tinyasr_file_next(file)) != nullptr) {
        if (!out.empty()) out += '\n';
        out += json;  // sao chép ngay, chuỗi gốc hết hạn ở lần gọi sau
    }
    return out;
}

// tinylid nạp một lần, giữ suốt vòng đời tiến trình.
std::mutex gLidMutex;
TinylidModel* gLid = nullptr;
std::vector<unsigned char> gLidBytes;  // giữ bộ đệm nếu upstream mượn con trỏ
std::vector<unsigned char> gVadBytes;

bool ensureLid(const std::string& lidPath, const std::string& vadPath, std::string* error) {
    std::lock_guard<std::mutex> lock(gLidMutex);
    if (gLid != nullptr) return true;
    if (!readWholeFile(lidPath, &gLidBytes)) {
        *error = "Không đọc được model nhận diện ngôn ngữ: " + lidPath;
        return false;
    }
    if (!readWholeFile(vadPath, &gVadBytes)) {
        *error = "Không đọc được model VAD: " + vadPath;
        return false;
    }
    gLid = tinylid_load(gLidBytes.data(), gLidBytes.size());
    if (gLid == nullptr) {
        *error = "Không nạp được model nhận diện ngôn ngữ (tinylid_load trả về NULL).";
        return false;
    }
    tinylid_set_vad(gLid, gVadBytes.data(), gVadBytes.size());
    tinylid_set_threads(gLid, 2);
    return true;
}

}  // namespace

extern "C" {

// Nạp model ASR (.tzf đã giải nén) + Silero VAD. Trả về handle (0 nếu lỗi,
// kèm ném RuntimeException với thông điệp tiếng Việt + lỗi gốc upstream).
JNIEXPORT jlong JNICALL
Java_com_basoncao_ngherachu_NativeEngine_nativeLoadModel(
        JNIEnv* env, jobject /*thiz*/, jstring modelPath, jstring vadPath, jint threads) {
    std::string model = jstringToUtf8(env, modelPath);
    std::string vad = jstringToUtf8(env, vadPath);
    char err[512] = {0};
    tinyasr_models* models = tinyasr_load_file(model.c_str(), vad.c_str(), err, sizeof(err));
    if (models == nullptr) {
        throwRuntime(env, std::string("Không nạp được model nhận dạng. Lỗi gốc: ") +
                              (err[0] ? err : "(không rõ)"));
        return 0;
    }
    if (threads > 0) {
        tinyasr_set_threads(models, static_cast<uint32_t>(threads));
    }
    auto* handle = new ModelHandle();
    handle->models = models;
    return reinterpret_cast<jlong>(handle);
}

JNIEXPORT void JNICALL
Java_com_basoncao_ngherachu_NativeEngine_nativeFreeModel(
        JNIEnv* /*env*/, jobject /*thiz*/, jlong handle) {
    auto* model = reinterpret_cast<ModelHandle*>(handle);
    if (model == nullptr) return;
    if (model->models != nullptr) tinyasr_free(model->models);
    delete model;
}

// Mở một lượt nhận dạng file cho đúng một ngôn ngữ ("vi" hoặc "en").
// beam = 0: mặc định upstream (4, chính xác hơn); beam = 1: nhanh (partial).
JNIEXPORT jlong JNICALL
Java_com_basoncao_ngherachu_NativeEngine_nativeFileNew(
        JNIEnv* env, jobject /*thiz*/, jlong modelHandle, jstring lang, jint beam) {
    auto* model = reinterpret_cast<ModelHandle*>(modelHandle);
    if (model == nullptr || model->models == nullptr) {
        throwRuntime(env, "Model nhận dạng chưa được nạp.");
        return 0;
    }
    std::string language = jstringToUtf8(env, lang);
    char err[512] = {0};
    tinyasr_file* file = tinyasr_file_new(model->models, language.c_str(),
                                          static_cast<int>(beam), err, sizeof(err));
    if (file == nullptr) {
        throwRuntime(env, std::string("Không mở được lượt nhận dạng cho ngôn ngữ '") +
                              language + "'. Lỗi gốc: " + (err[0] ? err : "(không rõ)"));
        return 0;
    }
    auto* handle = new FileHandle();
    handle->owner = model;
    handle->file = file;
    return reinterpret_cast<jlong>(handle);
}

// Đẩy PCM float 16 kHz mono [-1, 1]; trả về các mảng JSON từ đã sẵn sàng
// (mỗi dòng một mảng [{"text","start","end"}, ...]), có thể rỗng.
JNIEXPORT jstring JNICALL
Java_com_basoncao_ngherachu_NativeEngine_nativeFilePush(
        JNIEnv* env, jobject /*thiz*/, jlong fileHandle, jfloatArray pcm) {
    auto* handle = reinterpret_cast<FileHandle*>(fileHandle);
    if (handle == nullptr || handle->file == nullptr) {
        throwRuntime(env, "Lượt nhận dạng đã đóng.");
        return env->NewStringUTF("");
    }
    jsize length = env->GetArrayLength(pcm);
    std::vector<float> samples(static_cast<size_t>(length));
    if (length > 0) {
        env->GetFloatArrayRegion(pcm, 0, length, samples.data());
    }
    std::string json;
    {
        std::lock_guard<std::mutex> lock(handle->owner->mutex);
        if (!samples.empty()) {
            tinyasr_file_push(handle->file, samples.data(), samples.size());
        }
        json = drainFileJson(handle->file);
    }
    return env->NewStringUTF(json.c_str());
}

// Kết thúc lượt nhận dạng, trả về JSON còn lại.
JNIEXPORT jstring JNICALL
Java_com_basoncao_ngherachu_NativeEngine_nativeFileFinish(
        JNIEnv* env, jobject /*thiz*/, jlong fileHandle) {
    auto* handle = reinterpret_cast<FileHandle*>(fileHandle);
    if (handle == nullptr || handle->file == nullptr) {
        return env->NewStringUTF("");
    }
    std::string json;
    {
        std::lock_guard<std::mutex> lock(handle->owner->mutex);
        tinyasr_file_finish(handle->file);
        json = drainFileJson(handle->file);
    }
    return env->NewStringUTF(json.c_str());
}

JNIEXPORT void JNICALL
Java_com_basoncao_ngherachu_NativeEngine_nativeFileFree(
        JNIEnv* /*env*/, jobject /*thiz*/, jlong fileHandle) {
    auto* handle = reinterpret_cast<FileHandle*>(fileHandle);
    if (handle == nullptr) return;
    if (handle->file != nullptr) tinyasr_file_free(handle->file);
    delete handle;
}

// Nhận diện ngôn ngữ trong hai ứng viên "vi,en" bằng tinylid.
// Trả về "vi|0.93" / "en|0.87", hoặc "" nếu không nhận diện được.
JNIEXPORT jstring JNICALL
Java_com_basoncao_ngherachu_NativeEngine_nativeDetectLanguage(
        JNIEnv* env, jobject /*thiz*/, jstring lidPath, jstring vadPath, jfloatArray pcm) {
    std::string error;
    if (!ensureLid(jstringToUtf8(env, lidPath), jstringToUtf8(env, vadPath), &error)) {
        LOGE("%s", error.c_str());
        return env->NewStringUTF("");
    }
    jsize length = env->GetArrayLength(pcm);
    if (length <= 0) return env->NewStringUTF("");
    std::vector<float> samples(static_cast<size_t>(length));
    env->GetFloatArrayRegion(pcm, 0, length, samples.data());

    char lang[32] = {0};
    float probability = -1.0f;
    int ok = 0;
    {
        std::lock_guard<std::mutex> lock(gLidMutex);
        ok = tinylid_detect(gLid, samples.data(), samples.size(), "vi,en",
                            lang, sizeof(lang), &probability);
    }
    if (ok != 1 || lang[0] == '\0') {
        return env->NewStringUTF("");
    }
    char out[64];
    std::snprintf(out, sizeof(out), "%s|%.3f", lang, static_cast<double>(probability));
    return env->NewStringUTF(out);
}

}  // extern "C"
