// JNI bridge for app.stillwater.ai.speech.WhisperEngine: one whisper.cpp context per handle.
// Not run in the build container (no device); see WhisperEngine.kt for what needs checking on one.
#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <memory>
#include <string>
#include <vector>

#if defined(__aarch64__) || defined(__arm__)
#include <asm/hwcap.h>
#include <sys/auxv.h>
#endif

#include "jni_util.h"
#include "whisper.h"

namespace {

constexpr const char* kTag = "stillwater_whisper";

struct Engine {
    whisper_context* ctx = nullptr;
    int threads = 1;
    // Sticky, as in the stems engine: once set, every transcribe() on this engine stops early.
    std::atomic<bool> cancelled{false};

    ~Engine() {
        if (ctx != nullptr) whisper_free(ctx);
    }
};

Engine* FromHandle(jlong handle) { return reinterpret_cast<Engine*>(handle); }

bool AbortRequested(void* user_data) {
    return static_cast<Engine*>(user_data)->cancelled.load(std::memory_order_relaxed);
}

// whisper.cpp logs through ggml's logger; send it to logcat instead of stderr (which Android drops).
void LogToLogcat(ggml_log_level level, const char* text, void*) {
    int priority = ANDROID_LOG_DEBUG;
    if (level == GGML_LOG_LEVEL_ERROR) priority = ANDROID_LOG_ERROR;
    else if (level == GGML_LOG_LEVEL_WARN) priority = ANDROID_LOG_WARN;
    else if (level == GGML_LOG_LEVEL_INFO) priority = ANDROID_LOG_INFO;
    __android_log_write(priority, kTag, text);
}

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_app_stillwater_ai_speech_WhisperEngine_nativeCpuSupported(JNIEnv*, jclass) {
#if defined(__aarch64__)
    // ggml's CPU code is built for armv8.2-a+dotprod (see CMakeLists.txt); this function is
    // compiled for the plain ABI baseline, so it is safe to call on any arm64 CPU.
    const unsigned long hwcap = getauxval(AT_HWCAP);
    return (hwcap & HWCAP_ASIMD) && (hwcap & HWCAP_ASIMDDP) ? JNI_TRUE : JNI_FALSE;
#elif defined(__arm__)
    return (getauxval(AT_HWCAP) & HWCAP_NEON) ? JNI_TRUE : JNI_FALSE;
#elif defined(__x86_64__)
    __builtin_cpu_init();
    return __builtin_cpu_supports("sse4.2") ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jlong JNICALL
Java_app_stillwater_ai_speech_WhisperEngine_nativeOpen(JNIEnv* env, jclass, jstring jpath, jint threads) {
    std::string path;
    if (!stillwater::ToStdString(env, jpath, path)) return 0;
    try {
        whisper_log_set(LogToLogcat, nullptr);
        auto engine = std::make_unique<Engine>();
        whisper_context_params params = whisper_context_default_params();
        params.use_gpu = false;  // CPU backend only
        engine->ctx = whisper_init_from_file_with_params(path.c_str(), params);
        if (engine->ctx == nullptr) {
            stillwater::ThrowIo(env, "Could not load the speech model");
            return 0;
        }
        engine->threads = threads < 1 ? 1 : threads;
        return reinterpret_cast<jlong>(engine.release());
    } catch (...) {
        stillwater::ThrowCurrentAsIo(env, "Could not load the speech model");
        return 0;
    }
}

// Transcribes 16 kHz mono float samples. `language` is an ISO code or null for auto-detect;
// `prompt` (nullable) primes the decoder, e.g. with the text before a resumed chunk. Earlier calls'
// text carries over as context on its own (no_context = false). Returns the segment count, or -1
// when cancelled; throws an IOException on failure. Read segments with nativeSegment*.
JNIEXPORT jint JNICALL
Java_app_stillwater_ai_speech_WhisperEngine_nativeTranscribe(JNIEnv* env, jclass, jlong handle, jfloatArray jsamples,
                                                             jstring jlanguage, jstring jprompt) {
    Engine* engine = FromHandle(handle);
    if (engine->cancelled.load()) return -1;
    std::string language = "auto";
    std::string prompt;
    if (jlanguage != nullptr && !stillwater::ToStdString(env, jlanguage, language)) return 0;
    if (jprompt != nullptr && !stillwater::ToStdString(env, jprompt, prompt)) return 0;
    const jsize n = env->GetArrayLength(jsamples);
    std::vector<float> samples(static_cast<size_t>(n));
    env->GetFloatArrayRegion(jsamples, 0, n, samples.data());
    if (env->ExceptionCheck()) return 0;
    try {
        whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        params.n_threads = engine->threads;
        params.language = language.c_str();
        params.detect_language = false;
        params.translate = false;
        params.no_context = false;
        params.no_timestamps = false;
        params.single_segment = false;
        params.print_special = false;
        params.print_progress = false;
        params.print_realtime = false;
        params.print_timestamps = false;
        params.initial_prompt = prompt.empty() ? nullptr : prompt.c_str();
        params.abort_callback = AbortRequested;
        params.abort_callback_user_data = engine;
        const int rc = whisper_full(engine->ctx, params, samples.data(), static_cast<int>(samples.size()));
        if (engine->cancelled.load()) return -1;
        if (rc != 0) {
            stillwater::ThrowIo(env, "Speech recognition failed (" + std::to_string(rc) + ")");
            return 0;
        }
        return whisper_full_n_segments(engine->ctx);
    } catch (...) {
        stillwater::ThrowCurrentAsIo(env, "Speech recognition failed");
        return 0;
    }
}

// Segment start / end in milliseconds from the start of the last transcribed buffer.
JNIEXPORT jlong JNICALL
Java_app_stillwater_ai_speech_WhisperEngine_nativeSegmentStartMs(JNIEnv*, jclass, jlong handle, jint i) {
    return static_cast<jlong>(whisper_full_get_segment_t0(FromHandle(handle)->ctx, i)) * 10;
}

JNIEXPORT jlong JNICALL
Java_app_stillwater_ai_speech_WhisperEngine_nativeSegmentEndMs(JNIEnv*, jclass, jlong handle, jint i) {
    return static_cast<jlong>(whisper_full_get_segment_t1(FromHandle(handle)->ctx, i)) * 10;
}

// The segment's text as UTF-8 bytes (a segment can end inside a multi-byte character, which
// NewStringUTF would reject; Kotlin decodes leniently).
JNIEXPORT jbyteArray JNICALL
Java_app_stillwater_ai_speech_WhisperEngine_nativeSegmentText(JNIEnv* env, jclass, jlong handle, jint i) {
    const char* text = whisper_full_get_segment_text(FromHandle(handle)->ctx, i);
    const std::string value = text == nullptr ? std::string() : std::string(text);
    jbyteArray out = env->NewByteArray(static_cast<jsize>(value.size()));
    if (out == nullptr) return nullptr;
    env->SetByteArrayRegion(out, 0, static_cast<jsize>(value.size()), reinterpret_cast<const jbyte*>(value.data()));
    return out;
}

JNIEXPORT void JNICALL
Java_app_stillwater_ai_speech_WhisperEngine_nativeCancel(JNIEnv*, jclass, jlong handle) {
    FromHandle(handle)->cancelled.store(true);
}

JNIEXPORT void JNICALL
Java_app_stillwater_ai_speech_WhisperEngine_nativeClose(JNIEnv*, jclass, jlong handle) {
    delete FromHandle(handle);
}

}  // extern "C"
