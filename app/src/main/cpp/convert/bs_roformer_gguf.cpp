#ifndef _FILE_OFFSET_BITS
#define _FILE_OFFSET_BITS 64
#endif

#include "bs_roformer_gguf.h"

#include <cerrno>
#include <cstdio>
#include <cstring>
#include <memory>
#include <unordered_set>

#include "ggml.h"
#include "gguf.h"
#include "torch_checkpoint.h"

namespace stillwater::convert {

namespace {

constexpr const char* kArch = "bs_roformer";
// convert_to_gguf.py's defaults when --name / --description are not given.
constexpr const char* kName = "Mel-Band-Roformer Separator";
constexpr const char* kDescription = "Music source separation model";
constexpr uint32_t kFileTypeQ8_0 = 7;  // get_file_type_id(Q8_0)
constexpr uint32_t kQuantizationVersion = 2;

std::vector<std::string> Split(const std::string& s) {
    std::vector<std::string> parts;
    size_t start = 0;
    while (true) {
        const size_t dot = s.find('.', start);
        parts.push_back(s.substr(start, dot == std::string::npos ? std::string::npos : dot - start));
        if (dot == std::string::npos) return parts;
        start = dot + 1;
    }
}

bool Contains(const std::string& s, const char* part) { return s.find(part) != std::string::npos; }

bool StartsWith(const std::string& s, const char* prefix) { return s.rfind(prefix, 0) == 0; }

// parts[i] where the Python would raise IndexError.
const std::string& At(const std::vector<std::string>& parts, size_t i, const std::string& key) {
    if (i >= parts.size()) throw std::runtime_error("unexpected checkpoint key " + key);
    return parts[i];
}

struct Planned {
    const TorchTensor* source = nullptr;  // null for the generated buffers
    std::string name;
    ggml_type type = GGML_TYPE_F32;
    std::vector<int64_t> ne;              // ggml order (innermost first)
    std::vector<int32_t> buffer;          // generated buffer contents (I32)
};

struct GgmlContextDeleter {
    void operator()(ggml_context* ctx) const { ggml_free(ctx); }
};
struct GgufContextDeleter {
    void operator()(gguf_context* ctx) const { gguf_free(ctx); }
};
struct FileCloser {
    void operator()(std::FILE* f) const { std::fclose(f); }
};

void Write(std::FILE* f, const void* data, size_t n, const std::string& path) {
    if (n != 0 && std::fwrite(data, 1, n, f) != n) {
        throw std::runtime_error("cannot write " + path + ": " + std::strerror(errno));
    }
}

}  // namespace

std::string MapKeyName(const std::string& key) {
    const std::vector<std::string> parts = Split(key);
    std::string suffix = parts.back();
    if (suffix == "gamma") suffix = "weight";
    else if (suffix == "beta") suffix = "bias";

    if (StartsWith(key, "layers.")) {
        const std::string& layer_idx = At(parts, 1, key);
        const std::string type_str = At(parts, 2, key) == "0" ? "time" : "freq";
        const std::string blk = "blk." + layer_idx + "." + type_str;
        if (parts.size() >= 5 && parts[3] == "norm") return blk + "_norm." + suffix;
        if (parts.size() >= 6 && parts[3] == "layers") {
            const std::string& block_sub_idx = parts[5];
            if (block_sub_idx == "0") {
                if (parts.size() > 6) {
                    const std::string& sub = parts[6];
                    if (sub == "norm") return blk + "_attn_norm." + suffix;
                    if (sub == "to_qkv") return blk + "_attn_qkv." + suffix;
                    if (sub == "to_out") return blk + "_attn_out." + suffix;
                    if (sub == "to_gates") return blk + "_attn_gate." + suffix;
                }
            } else if (block_sub_idx == "1") {
                if (parts.size() >= 8 && parts[6] == "net") {
                    const std::string& net_idx = parts[7];
                    if (net_idx == "0") return blk + "_ff_norm." + suffix;
                    if (net_idx == "1") return blk + "_ff_in." + suffix;
                    if (net_idx == "4") return blk + "_ff_out." + suffix;
                }
            }
        }
    }
    if (StartsWith(key, "band_split.to_features")) {
        const std::string& band_idx = At(parts, 2, key);
        const std::string& layer_idx = At(parts, 3, key);
        if (layer_idx == "0") return "band_split." + band_idx + ".norm." + suffix;
        if (layer_idx == "1") return "band_split." + band_idx + ".linear." + suffix;
    }
    if (StartsWith(key, "mask_estimators")) {
        return "mask_est." + At(parts, 1, key) + ".freq." + At(parts, 3, key) + ".mlp." + At(parts, 5, key) +
               "." + suffix;
    }
    if (StartsWith(key, "final_norm")) return "final_norm." + suffix;

    std::string flat = key;
    for (char& c : flat) {
        if (c == '.') c = '_';
    }
    return flat;
}

bool ShouldQuantize(const std::string& name) {
    if (Contains(name, "bias")) return false;
    if (Contains(name, "norm.weight")) return false;
    return Contains(name, "weight");
}

void ConvertBsRoformerCheckpoint(const std::string& ckpt_path, const BsRoformerParams& p,
                                 const std::string& out_path, const ConversionProgress& progress) {
    if (p.freqs_per_bands.empty()) throw std::runtime_error("config has no freqs_per_bands");
    TorchCheckpoint ckpt(ckpt_path);

    // ---- generate_buffers_bs -----------------------------------------------------------------
    const int64_t audio_channels = p.stereo ? 2 : 1;
    const int64_t expected_freqs = p.stft_n_fft / 2 + 1;
    std::vector<Planned> plan;
    {
        Planned freq_indices{nullptr, "buffer_freq_indices", GGML_TYPE_I32, {expected_freqs * audio_channels}, {}};
        for (int64_t k = 0; k < expected_freqs * audio_channels; ++k) freq_indices.buffer.push_back(static_cast<int32_t>(k));
        Planned bands_per_freq{nullptr, "buffer_num_bands_per_freq", GGML_TYPE_I32, {expected_freqs}, {}};
        bands_per_freq.buffer.assign(static_cast<size_t>(expected_freqs), 1);
        Planned freqs_per_band{nullptr, "buffer_num_freqs_per_band", GGML_TYPE_I32,
                               {static_cast<int64_t>(p.freqs_per_bands.size())}, p.freqs_per_bands};
        plan.push_back(std::move(freq_indices));
        plan.push_back(std::move(bands_per_freq));
        plan.push_back(std::move(freqs_per_band));
    }

    // ---- weights, in state_dict order ----------------------------------------------------------
    uint64_t parameter_count = 0;
    std::unordered_set<std::string> names;
    for (const Planned& b : plan) names.insert(b.name);
    for (const TorchTensor& t : ckpt.tensors()) {
        if (!Contains(t.key, "freq_indices") && !Contains(t.key, "num_bands")) {
            parameter_count += static_cast<uint64_t>(t.numel());
        }
        std::string key = StartsWith(t.key, "module.") ? t.key.substr(7) : t.key;
        if (Contains(key, "freq_indices") || Contains(key, "num_bands_per_freq") ||
            Contains(key, "num_freqs_per_band")) {
            continue;
        }
        Planned w;
        w.source = &t;
        w.name = MapKeyName(key);
        if (w.name.size() >= GGML_MAX_NAME) throw std::runtime_error("tensor name too long: " + w.name);
        if (!names.insert(w.name).second) throw std::runtime_error("duplicate tensor name " + w.name);
        if (t.shape.size() > GGML_MAX_DIMS) throw std::runtime_error("tensor " + t.key + " has too many dimensions");
        for (size_t k = t.shape.size(); k-- > 0;) w.ne.push_back(t.shape[k]);
        if (w.ne.empty()) w.ne.push_back(1);  // a 0-d tensor (none in the known checkpoints)
        // should_quantize, and gguf-py's quantize() raises (-> F32 fallback) when the last
        // dimension is not a whole number of q8_0 blocks.
        w.type = ShouldQuantize(w.name) && w.ne[0] % ggml_blck_size(GGML_TYPE_Q8_0) == 0 ? GGML_TYPE_Q8_0
                                                                                        : GGML_TYPE_F32;
        plan.push_back(std::move(w));
    }

    // ---- metadata, in convert_to_gguf.py's order --------------------------------------------
    std::unique_ptr<gguf_context, GgufContextDeleter> gguf(gguf_init_empty());
    if (!gguf) throw std::bad_alloc();
    gguf_context* g = gguf.get();
    const std::string a = std::string(kArch) + ".";
    gguf_set_val_str(g, "general.architecture", kArch);
    gguf_set_val_str(g, "general.name", kName);
    gguf_set_val_str(g, "general.description", kDescription);
    gguf_set_val_u32(g, "general.file_type", kFileTypeQ8_0);
    gguf_set_arr_data(g, (a + "freqs_per_bands").c_str(), GGUF_TYPE_INT32, p.freqs_per_bands.data(),
                      p.freqs_per_bands.size());
    gguf_set_val_u32(g, "general.quantization_version", kQuantizationVersion);
    gguf_set_val_u64(g, "general.parameter_count", parameter_count);
    gguf_set_val_u32(g, (a + "dim").c_str(), p.dim);
    gguf_set_val_u32(g, (a + "depth").c_str(), p.depth);
    gguf_set_val_u32(g, (a + "num_bands").c_str(), static_cast<uint32_t>(p.freqs_per_bands.size()));
    gguf_set_val_u32(g, (a + "stft_n_fft").c_str(), p.stft_n_fft);
    gguf_set_val_u32(g, (a + "stft_hop_length").c_str(), p.stft_hop_length);
    gguf_set_val_u32(g, (a + "stft_win_length").c_str(), p.stft_win_length);
    gguf_set_val_bool(g, (a + "stft_normalized").c_str(), p.stft_normalized);
    gguf_set_val_bool(g, (a + "zero_dc").c_str(), p.zero_dc);
    gguf_set_val_u32(g, (a + "num_stems").c_str(), p.num_stems);
    gguf_set_val_bool(g, (a + "stereo").c_str(), p.stereo);
    gguf_set_val_u32(g, (a + "sample_rate").c_str(), p.sample_rate);
    gguf_set_val_u32(g, (a + "time_transformer_depth").c_str(), p.time_transformer_depth);
    gguf_set_val_u32(g, (a + "freq_transformer_depth").c_str(), p.freq_transformer_depth);
    gguf_set_val_u32(g, (a + "linear_transformer_depth").c_str(), p.linear_transformer_depth);
    gguf_set_val_u32(g, (a + "mask_estimator_depth").c_str(), p.mask_estimator_depth);
    gguf_set_val_u32(g, (a + "dim_head").c_str(), p.dim_head);
    gguf_set_val_u32(g, (a + "heads").c_str(), p.heads);
    gguf_set_val_u32(g, (a + "mlp_expansion_factor").c_str(), p.mlp_expansion_factor);
    gguf_set_val_bool(g, (a + "skip_connection").c_str(), p.skip_connection);
    gguf_set_val_u32(g, (a + "default_chunk_size").c_str(), p.default_chunk_size);
    gguf_set_val_u32(g, (a + "default_num_overlap").c_str(), p.default_num_overlap);

    // Tensor infos only (no data): ggml computes the offsets; the data is streamed below.
    ggml_init_params init{ggml_tensor_overhead() * (plan.size() + 1), nullptr, /*no_alloc=*/true};
    std::unique_ptr<ggml_context, GgmlContextDeleter> meta_ctx(ggml_init(init));
    if (!meta_ctx) throw std::bad_alloc();
    for (const Planned& t : plan) {
        ggml_tensor* tensor =
            ggml_new_tensor(meta_ctx.get(), t.type, static_cast<int>(t.ne.size()), t.ne.data());
        ggml_set_name(tensor, t.name.c_str());
        gguf_add_tensor(g, tensor);
    }

    std::unique_ptr<std::FILE, FileCloser> out(std::fopen(out_path.c_str(), "wb"));
    if (!out) throw std::runtime_error("cannot create " + out_path + ": " + std::strerror(errno));
    std::vector<uint8_t> bytes(gguf_get_meta_size(g));
    gguf_get_meta_data(g, bytes.data());
    Write(out.get(), bytes.data(), bytes.size(), out_path);

    const size_t alignment = gguf_get_alignment(g);
    const size_t total = plan.size();
    if (progress && !progress(0, total)) throw ConversionCancelled();
    std::vector<uint8_t> raw;
    std::vector<float> f32;
    const std::vector<uint8_t> zeros(alignment, 0);
    size_t offset = 0;
    for (size_t i = 0; i < plan.size(); ++i) {
        const Planned& t = plan[i];
        if (offset != gguf_get_tensor_offset(g, static_cast<int64_t>(i))) {
            throw std::logic_error("tensor offset mismatch for " + t.name);
        }
        const void* data = nullptr;
        size_t nbytes = 0;
        if (t.source == nullptr) {
            data = t.buffer.data();
            nbytes = t.buffer.size() * sizeof(int32_t);
        } else {
            ckpt.ReadTensor(*t.source, raw);
            const int64_t n = t.source->numel();
            f32.resize(static_cast<size_t>(n));
            switch (t.source->dtype) {
                case TorchDtype::kFloat32: std::memcpy(f32.data(), raw.data(), raw.size()); break;
                case TorchDtype::kFloat16:
                    ggml_fp16_to_fp32_row(reinterpret_cast<const ggml_fp16_t*>(raw.data()), f32.data(), n);
                    break;
                case TorchDtype::kBFloat16:
                    ggml_bf16_to_fp32_row(reinterpret_cast<const ggml_bf16_t*>(raw.data()), f32.data(), n);
                    break;
            }
            if (t.type == GGML_TYPE_F32) {
                data = f32.data();
                nbytes = f32.size() * sizeof(float);
            } else {
                const int64_t n_per_row = t.ne[0];
                const int64_t rows = n / n_per_row;
                raw.resize(ggml_row_size(t.type, n_per_row) * static_cast<size_t>(rows));
                nbytes = ggml_quantize_chunk(t.type, f32.data(), raw.data(), 0, rows, n_per_row, nullptr);
                data = raw.data();
            }
        }
        const size_t expected = gguf_get_tensor_size(g, static_cast<int64_t>(i));
        if (nbytes != expected) throw std::logic_error("tensor size mismatch for " + t.name);
        Write(out.get(), data, nbytes, out_path);
        const size_t padded = GGML_PAD(nbytes, alignment);
        Write(out.get(), zeros.data(), padded - nbytes, out_path);
        offset += padded;
        if (progress && !progress(i + 1, total)) throw ConversionCancelled();
    }
    std::FILE* f = out.release();
    if (std::fflush(f) != 0 || std::fclose(f) != 0) {
        throw std::runtime_error("cannot write " + out_path + ": " + std::strerror(errno));
    }
}

}  // namespace stillwater::convert
