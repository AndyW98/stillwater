#include <jni.h>

#include <algorithm>
#include <atomic>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <utility>
#include <vector>
#include <stdexcept>

#include "jni_util.h"
#include "llama.h"
#include "chat.h"
#include "common.h"
#include "sampling.h"

namespace {
using Templates = decltype(common_chat_templates_init(std::declval<llama_model*>(), std::string()));

// One loaded model, kept between replies; each reply gets a fresh context (the whole prompt is processed again).
struct Engine {
    int tokens;
    int threads;
    std::atomic<bool> stopped{false};
    llama_model* model = nullptr;
    std::optional<Templates> templates;

    Engine(int tokens, int threads) : tokens(tokens), threads(threads) {}
    Engine(const Engine&) = delete;
    Engine& operator=(const Engine&) = delete;
    ~Engine() {
        templates.reset();
        if (model) llama_model_free(model);
    }
};

Engine* engine(jlong handle) { return reinterpret_cast<Engine*>(handle); }

bool aborted(void* data) {
    return static_cast<Engine*>(data)->stopped.load(std::memory_order_relaxed);
}

bool model_loading(float, void* data) { return !aborted(data); }

constexpr int kBatchSize = 128;
constexpr int kReplyTokens = 768;

// Loads the model once; returns false when Stop aborted the load.
bool load(Engine& e, const std::string& path) {
    static std::once_flag backend;
    std::call_once(backend, llama_backend_init);
    if (e.model) return true;

    auto model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;
    model_params.progress_callback = model_loading;
    model_params.progress_callback_user_data = &e;
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model(
        llama_model_load_from_file(path.c_str(), model_params), llama_model_free);
    if (aborted(&e)) return false;
    if (!model) throw std::runtime_error("Couldn't load this GGUF as a chat model");
    e.templates.emplace(common_chat_templates_init(model.get(), ""));
    e.model = model.release();
    return true;
}

void chat(JNIEnv* env, Engine& e, const std::string& request, jobject callback) {
    if (!e.model || !e.templates) throw std::runtime_error("The on-device chat model isn't loaded");
    llama_model* const model = e.model;
    auto* const templates = e.templates->get();

    auto context_params = llama_context_default_params();
    context_params.n_ctx = e.tokens;
    context_params.n_batch = kBatchSize;
    context_params.n_ubatch = kBatchSize;
    context_params.n_threads = e.threads;
    context_params.n_threads_batch = e.threads;
    context_params.abort_callback = aborted;
    context_params.abort_callback_data = &e;
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx(
        llama_init_from_model(model, context_params), llama_free);
    if (!ctx) throw std::runtime_error("Couldn't allocate the on-device chat context");

    const auto payload = common_json::parse(request);
    const auto* vocab = llama_model_get_vocab(model);
    common_chat_templates_inputs input;
    input.messages = common_chat_msgs_parse_oaicompat(payload.at("messages"));
    input.enable_thinking = false;
    if (payload.contains("tools") && common_chat_templates_get_caps(templates).value("supports_tool_calls", false)) {
        input.tools = common_chat_tools_parse_oaicompat(payload.at("tools"));
    }
    common_chat_session conversation(templates, vocab, input);
    std::vector<llama_token> tokens;
    if (llama_vocab_get_add_bos(vocab)) tokens.push_back(llama_vocab_bos(vocab));
    for (const auto& part : conversation.prompt().parts) {
        auto part_tokens = common_tokenize(vocab, part.text, false, !part.is_input);
        tokens.insert(tokens.end(), part_tokens.begin(), part_tokens.end());
    }
    if (tokens.empty() || tokens.size() >= llama_n_ctx(ctx.get())) {
        throw std::runtime_error("The local chat context is full. Start a new chat or shorten the message");
    }

    auto method = env->GetMethodID(env->GetObjectClass(callback), "emit", "([B)V");
    if (!method) return;
    const auto emit = [&](const common_json& payload) {
        const auto encoded = payload.dump_safe();
        auto message = env->NewByteArray(encoded.size());
        if (!message) return false;
        env->SetByteArrayRegion(message, 0, encoded.size(), reinterpret_cast<const jbyte*>(encoded.data()));
        if (!env->ExceptionCheck()) env->CallVoidMethod(callback, method, message);
        env->DeleteLocalRef(message);
        return !env->ExceptionCheck();
    };
    if (!emit({{"tokens", tokens.size()}})) return;

    for (size_t i = 0; i < tokens.size(); i += kBatchSize) {
        if (aborted(&e)) return;
        auto n = std::min<size_t>(kBatchSize, tokens.size() - i);
        if (llama_decode(ctx.get(), llama_batch_get_one(tokens.data() + i, n)) != 0) {
            if (aborted(&e)) return;
            throw std::runtime_error("Couldn't process the local chat prompt");
        }
    }

    common_params_sampling sampling;
    conversation.apply_sampling(sampling);
    common_sampler_ptr sampler(common_sampler_init(model, sampling));
    if (!sampler) throw std::runtime_error("Couldn't configure the local chat sampler");
    for (auto token : tokens) common_sampler_accept(sampler.get(), token, false);

    std::string shown;
    const auto show_text = [&](const std::string& text) {
        if (text.size() <= shown.size() || text.compare(0, shown.size(), shown) != 0) return true;
        const auto delta = text.substr(shown.size());
        try {
            // A token can end halfway through a UTF-8 character. Wait for the next token.
            common_json::make(delta).dump();
        } catch (const common_json_error&) {
            return true;
        }
        shown = text;
        return emit({{"text", delta}});
    };

    const auto limit = std::min<size_t>(kReplyTokens, llama_n_ctx(ctx.get()) - tokens.size());
    for (size_t i = 0; i < limit && !aborted(&e); ++i) {
        auto token = common_sampler_sample(sampler.get(), ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) break;
        common_sampler_accept(sampler.get(), token, true);
        common_chat_input chunk;
        chunk.append(common_token_to_piece(vocab, token, true), token);
        if (!show_text(conversation.feed(chunk).content)) return;
        if (i + 1 < limit && llama_decode(ctx.get(), llama_batch_get_one(&token, 1)) != 0) {
            if (aborted(&e)) return;
            throw std::runtime_error("Couldn't continue the local chat reply");
        }
    }
    if (aborted(&e)) return;
    const auto& reply = conversation.finish();
    const auto final_text = common_json::parse(common_json::make(reply.content).dump_safe()).get<std::string>();
    if (!show_text(final_text)) return;
    if (!input.tools.empty() && !reply.tool_calls.empty()) {
        static std::atomic<uint64_t> call_id{0};
        auto calls = common_json::array();
        for (const auto& call : reply.tool_calls) {
            const auto id = call.id.empty() ? "local_call_" + std::to_string(++call_id) : call.id;
            calls.push_back({{"id", id}, {"name", call.name}, {"argumentsJson", call.arguments}});
        }
        emit({{"calls", std::move(calls)}});
    }
}
}

extern "C" {
JNIEXPORT jlong JNICALL
Java_app_stillwater_ai_provider_LlamaEngine_nativeCreate(JNIEnv*, jclass, jint context, jint threads) {
    return reinterpret_cast<jlong>(new (std::nothrow) Engine(context, threads));
}

JNIEXPORT jboolean JNICALL
Java_app_stillwater_ai_provider_LlamaEngine_nativeLoad(JNIEnv* env, jclass, jlong handle, jstring file) {
    try {
        std::string path;
        if (!stillwater::ToStdString(env, file, path)) return JNI_FALSE;
        return load(*engine(handle), path) ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        stillwater::ThrowCurrentAsIo(env, "Couldn't load the on-device chat model");
        return JNI_FALSE;
    }
}

JNIEXPORT void JNICALL
Java_app_stillwater_ai_provider_LlamaEngine_nativeChat(
    JNIEnv* env, jclass, jlong handle, jbyteArray json, jobject callback
) {
    try {
        std::string request(env->GetArrayLength(json), '\0');
        env->GetByteArrayRegion(json, 0, request.size(), reinterpret_cast<jbyte*>(request.data()));
        if (!env->ExceptionCheck()) chat(env, *engine(handle), request, callback);
    } catch (...) {
        if (!aborted(engine(handle))) stillwater::ThrowCurrentAsIo(env, "On-device chat failed");
    }
}

// Clears Stop before the next reply (called before the reply starts, so a Stop sent meanwhile still counts).
JNIEXPORT void JNICALL
Java_app_stillwater_ai_provider_LlamaEngine_nativeReset(JNIEnv*, jclass, jlong handle) {
    engine(handle)->stopped.store(false, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
Java_app_stillwater_ai_provider_LlamaEngine_nativeStop(JNIEnv*, jclass, jlong handle) {
    engine(handle)->stopped.store(true, std::memory_order_relaxed);
}

JNIEXPORT void JNICALL
Java_app_stillwater_ai_provider_LlamaEngine_nativeClose(JNIEnv*, jclass, jlong handle) {
    delete engine(handle);
}
}
