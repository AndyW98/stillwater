// JNI bridge for app.stillwater.isolation.NativeCheckpointConverter: runs the checkpoint to GGUF
// converter (convert/bs_roformer_gguf.h) and reports progress to a Kotlin callback, which can
// cancel. Checked on the host against the Python converter (scripts/ckpt-to-gguf/); the JNI
// layer itself only runs on a device.
#include <jni.h>

#include <string>

#include "bs_roformer_gguf.h"
#include "jni_util.h"
#include "torch_checkpoint.h"

namespace {

// Must match BsRoformerConfig.nativeParams() in Kotlin.
constexpr jsize kParamCount = 20;

}  // namespace

extern "C" {

// Returns JNI_TRUE when the file was written, JNI_FALSE when the listener cancelled (or threw:
// its exception is then pending). Failures throw java.io.IOException.
JNIEXPORT jboolean JNICALL
Java_app_stillwater_isolation_NativeCheckpointConverter_nativeConvert(JNIEnv* env, jclass, jstring jckpt,
                                                                      jstring jout, jintArray jparams,
                                                                      jintArray jfreqs, jobject listener) {
    using namespace stillwater::convert;
    std::string ckpt;
    std::string out;
    if (!stillwater::ToStdString(env, jckpt, ckpt) || !stillwater::ToStdString(env, jout, out)) return JNI_FALSE;
    if (env->GetArrayLength(jparams) != kParamCount) {
        stillwater::ThrowIo(env, "Model conversion: wrong number of parameters");
        return JNI_FALSE;
    }
    jint v[kParamCount];
    env->GetIntArrayRegion(jparams, 0, kParamCount, v);
    BsRoformerParams p;
    p.dim = static_cast<uint32_t>(v[0]);
    p.depth = static_cast<uint32_t>(v[1]);
    p.stft_n_fft = static_cast<uint32_t>(v[2]);
    p.stft_hop_length = static_cast<uint32_t>(v[3]);
    p.stft_win_length = static_cast<uint32_t>(v[4]);
    p.stft_normalized = v[5] != 0;
    p.zero_dc = v[6] != 0;
    p.num_stems = static_cast<uint32_t>(v[7]);
    p.stereo = v[8] != 0;
    p.sample_rate = static_cast<uint32_t>(v[9]);
    p.time_transformer_depth = static_cast<uint32_t>(v[10]);
    p.freq_transformer_depth = static_cast<uint32_t>(v[11]);
    p.linear_transformer_depth = static_cast<uint32_t>(v[12]);
    p.mask_estimator_depth = static_cast<uint32_t>(v[13]);
    p.dim_head = static_cast<uint32_t>(v[14]);
    p.heads = static_cast<uint32_t>(v[15]);
    p.mlp_expansion_factor = static_cast<uint32_t>(v[16]);
    p.skip_connection = v[17] != 0;
    p.default_chunk_size = static_cast<uint32_t>(v[18]);
    p.default_num_overlap = static_cast<uint32_t>(v[19]);
    const jsize n_freqs = env->GetArrayLength(jfreqs);
    p.freqs_per_bands.resize(static_cast<size_t>(n_freqs));
    env->GetIntArrayRegion(jfreqs, 0, n_freqs, reinterpret_cast<jint*>(p.freqs_per_bands.data()));

    jclass listener_class = env->GetObjectClass(listener);
    jmethodID on_tensor = env->GetMethodID(listener_class, "onTensor", "(II)Z");
    if (on_tensor == nullptr) return JNI_FALSE;  // NoSuchMethodError is pending

    try {
        ConvertBsRoformerCheckpoint(ckpt, p, out, [&](size_t done, size_t total) {
            const jboolean go = env->CallBooleanMethod(listener, on_tensor, static_cast<jint>(done),
                                                       static_cast<jint>(total));
            return !env->ExceptionCheck() && go == JNI_TRUE;
        });
        return JNI_TRUE;
    } catch (const ConversionCancelled&) {
        return JNI_FALSE;
    } catch (const CheckpointError& e) {
        stillwater::ThrowIo(env, std::string("Can't read the model checkpoint: ") + e.what());
        return JNI_FALSE;
    } catch (...) {
        stillwater::ThrowCurrentAsIo(env, "Model conversion failed");
        return JNI_FALSE;
    }
}

}  // extern "C"
