// JNI bridge for app.stillwater.isolation.StemEngine: one BSRoformer.cpp Inference per handle.
// Not run in the build container (no device); see StemEngine.kt for what needs checking on one.
#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <memory>
#include <string>
#include <vector>

#if defined(__aarch64__) || defined(__arm__)
#include <asm/hwcap.h>
#include <sys/auxv.h>
#endif

#include "bs_roformer/inference.h"
#include "jni_util.h"

namespace {

constexpr const char* kTag = "stillwater_stems";

struct Engine {
    std::unique_ptr<Inference> inference;
    // Sticky: once set, every separate() on this engine stops early; the engine is then only
    // good for close(). (Never reset, so a cancel that lands just before a run is not lost.)
    std::atomic<bool> cancelled{false};
};

Engine* FromHandle(jlong handle) { return reinterpret_cast<Engine*>(handle); }

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_app_stillwater_isolation_StemEngine_nativeCpuSupported(JNIEnv*, jclass) {
#if defined(__aarch64__)
    // ggml's CPU code is built for armv8.2-a+dotprod (see CMakeLists.txt). This function itself
    // is compiled for the plain ABI baseline, so it is safe to call on any arm64 CPU.
    const unsigned long hwcap = getauxval(AT_HWCAP);
    return (hwcap & HWCAP_ASIMD) && (hwcap & HWCAP_ASIMDDP) ? JNI_TRUE : JNI_FALSE;
#elif defined(__arm__)
    // armeabi-v7a: the NDK builds with NEON, so ggml's NEON code paths are compiled in.
    return (getauxval(AT_HWCAP) & HWCAP_NEON) ? JNI_TRUE : JNI_FALSE;
#elif defined(__x86_64__)
    __builtin_cpu_init();
    return __builtin_cpu_supports("sse4.2") ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_FALSE;  // no engine is built for other ABIs
#endif
}

JNIEXPORT jlong JNICALL
Java_app_stillwater_isolation_StemEngine_nativeOpen(JNIEnv* env, jclass, jstring jpath, jint threads,
                                                    jint stem) {
    std::string path;
    if (!stillwater::ToStdString(env, jpath, path)) return 0;
    try {
        auto engine = std::make_unique<Engine>();
        // stem >= 0: only that stem's mask estimator is loaded (bsroformer/PATCHES.md, patch 6).
        engine->inference = std::make_unique<Inference>(path, static_cast<int>(stem));
        engine->inference->SetThreads(threads);
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "model loaded: %d stems (stem %d loaded) at %d Hz, chunk %d, overlap %d, %d threads",
                            engine->inference->GetNumStems(), static_cast<int>(stem),
                            engine->inference->GetSampleRate(),
                            engine->inference->GetDefaultChunkSize(),
                            engine->inference->GetDefaultNumOverlap(), static_cast<int>(threads));
        return reinterpret_cast<jlong>(engine.release());
    } catch (...) {
        stillwater::ThrowCurrentAsIo(env, "Could not load the separation model");
        return 0;
    }
}

JNIEXPORT jint JNICALL
Java_app_stillwater_isolation_StemEngine_nativeStemCount(JNIEnv*, jclass, jlong handle) {
    return FromHandle(handle)->inference->GetNumStems();
}

JNIEXPORT jint JNICALL
Java_app_stillwater_isolation_StemEngine_nativeSampleRate(JNIEnv*, jclass, jlong handle) {
    return FromHandle(handle)->inference->GetSampleRate();
}

JNIEXPORT jfloatArray JNICALL
Java_app_stillwater_isolation_StemEngine_nativeSeparate(JNIEnv* env, jclass, jlong handle,
                                                        jfloatArray jinput, jint stem) {
    Engine* engine = FromHandle(handle);
    try {
        const jsize n = env->GetArrayLength(jinput);
        std::vector<float> input(static_cast<size_t>(n));
        env->GetFloatArrayRegion(jinput, 0, n, input.data());
        if (env->ExceptionCheck()) return nullptr;

        Inference& inference = *engine->inference;
        inference.SetStem(stem);
        // One model pass over the whole window (ruling R7): the caller already cuts the recording into
        // overlapping windows and crossfades them, so the engine's own 2-way overlap would only double
        // the work. Very short windows are zero-padded to one second so the STFT has enough samples.
        const int frames = static_cast<int>(n / 2);
        const int chunk = std::max(frames, inference.GetSampleRate());
        auto stems = inference.Process(input, chunk, 1, nullptr,
                                       [engine]() { return engine->cancelled.load(); });
        if (stems.size() != 1 || stems[0].size() != input.size()) {
            stillwater::ThrowIo(env, "Separation returned " + std::to_string(stems.size()) +
                                         " stems of " +
                                         std::to_string(stems.empty() ? 0 : stems[0].size()) +
                                         " samples for " + std::to_string(input.size()) +
                                         " input samples");
            return nullptr;
        }
        jfloatArray out = env->NewFloatArray(n);
        if (out == nullptr) return nullptr;  // OutOfMemoryError is pending
        env->SetFloatArrayRegion(out, 0, n, stems[0].data());
        return out;
    } catch (...) {
        if (engine->cancelled.load()) {
            stillwater::ThrowIo(env, "Separation cancelled");
        } else {
            stillwater::ThrowCurrentAsIo(env, "Separation failed");
        }
        return nullptr;
    }
}

JNIEXPORT void JNICALL
Java_app_stillwater_isolation_StemEngine_nativeCancel(JNIEnv*, jclass, jlong handle) {
    FromHandle(handle)->cancelled.store(true);
}

JNIEXPORT void JNICALL
Java_app_stillwater_isolation_StemEngine_nativeClose(JNIEnv*, jclass, jlong handle) {
    delete FromHandle(handle);
}

}  // extern "C"
