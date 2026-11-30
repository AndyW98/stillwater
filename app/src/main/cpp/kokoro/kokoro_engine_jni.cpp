#include <jni.h>

#include <algorithm>
#include <cmath>
#include <limits>
#include <memory>
#include <string>

#include "ggml.h"
#include "jni_util.h"
#include "models/loaders.h"

namespace {
using Runner = tts_generation_runner;
Runner* runner(jlong handle) { return reinterpret_cast<Runner*>(handle); }

bool is_kokoro(const char* path) {
    std::unique_ptr<gguf_context, decltype(&gguf_free)> meta(
        gguf_init_from_file(path, {true, nullptr}), gguf_free);
    if (!meta) return false;
    const auto arch = gguf_find_key(meta.get(), "general.architecture");
    const auto phonemizer = gguf_find_key(meta.get(), "phonemizer.type");
    return arch >= 0 && gguf_get_kv_type(meta.get(), arch) == GGUF_TYPE_STRING
        && std::string_view(gguf_get_val_str(meta.get(), arch)) == "kokoro"
        && phonemizer >= 0 && gguf_get_kv_type(meta.get(), phonemizer) == GGUF_TYPE_UINT32
        && gguf_get_val_u32(meta.get(), phonemizer) == 0;
}

std::string utf8(JNIEnv* env, jbyteArray bytes) {
    std::string text(env->GetArrayLength(bytes), '\0');
    env->GetByteArrayRegion(bytes, 0, text.size(), reinterpret_cast<jbyte*>(text.data()));
    return text;
}
}

extern "C" {
JNIEXPORT jlong JNICALL
Java_app_stillwater_ai_speech_KokoroEngine_nativeOpen(JNIEnv* env, jclass, jstring file, jint threads) {
    try {
        std::string path;
        if (!stillwater::ToStdString(env, file, path)) return 0;
        if (!is_kokoro(path.c_str())) return 0;
        return reinterpret_cast<jlong>(runner_from_file(path.c_str(), threads, {}).release());
    } catch (...) {
        return 0;
    }
}

JNIEXPORT jobjectArray JNICALL
Java_app_stillwater_ai_speech_KokoroEngine_nativeVoices(JNIEnv* env, jclass, jlong handle) {
    try {
        const auto voices = runner(handle)->list_voices();
        jclass string_class = env->FindClass("java/lang/String");
        if (!string_class) return nullptr;
        auto result = env->NewObjectArray(voices.size(), string_class, nullptr);
        if (!result) return nullptr;
        for (size_t i = 0; i < voices.size(); ++i) {
            jstring voice = env->NewStringUTF(std::string(voices[i]).c_str());
            if (!voice) return nullptr;
            env->SetObjectArrayElement(result, i, voice);
            env->DeleteLocalRef(voice);
        }
        return result;
    } catch (...) {
        return nullptr;
    }
}

JNIEXPORT jfloatArray JNICALL
Java_app_stillwater_ai_speech_KokoroEngine_nativeSynthesize(
    JNIEnv* env, jclass, jlong handle, jbyteArray text, jstring voice, jfloat speed
) {
    try {
        auto* engine = runner(handle);
        std::string voice_id;
        if (!stillwater::ToStdString(env, voice, voice_id)) return nullptr;
        const auto voices = engine->list_voices();
        if (std::find(voices.begin(), voices.end(), voice_id) == voices.end()) return nullptr;
        tts_response response{};
        generation_configuration config(voice_id);
        config.speed = std::isfinite(speed) ? std::clamp(speed, 0.5f, 2.0f) : 1.0f;
        engine->generate(utf8(env, text).c_str(), response, config);
        if (response.n_outputs > std::numeric_limits<jsize>::max()) return nullptr;
        auto result = env->NewFloatArray(response.n_outputs);
        if (result && response.n_outputs) env->SetFloatArrayRegion(result, 0, response.n_outputs, response.data);
        return result;
    } catch (...) {
        return nullptr;
    }
}

JNIEXPORT void JNICALL
Java_app_stillwater_ai_speech_KokoroEngine_nativeStop(JNIEnv*, jclass, jlong handle) {
    runner(handle)->cancel();
}

JNIEXPORT void JNICALL
Java_app_stillwater_ai_speech_KokoroEngine_nativeClose(JNIEnv*, jclass, jlong handle) {
    delete runner(handle);
}
}
