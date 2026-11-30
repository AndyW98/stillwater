// Converts a BS-RoFormer PyTorch checkpoint to the q8_0 GGUF that BSRoformer.cpp loads, matching
// BSRoformer.cpp's scripts/convert_to_gguf.py (revision a7b9625, `--arch bs --dtype q8_0`, default
// --name/--description): the same metadata keys, values and types in the same order, the same
// tensor names, shapes, types and order, the same bytes (q8_0 via ggml_quantize_chunk), and
// 32-byte alignment. Streams one tensor at a time, so memory stays at a few times the largest
// tensor. Pure C++ on top of ggml; no Android dependency (also built on the host by
// scripts/ckpt-to-gguf/ to check it against the Python converter).
#pragma once

#include <cstdint>
#include <functional>
#include <stdexcept>
#include <string>
#include <vector>

namespace stillwater::convert {

// The model hyper-parameters the converter writes, already resolved with convert_to_gguf.py's
// defaults (the app parses the YAML config in Kotlin: BsRoformerConfig).
struct BsRoformerParams {
    uint32_t dim = 0;
    uint32_t depth = 0;
    uint32_t stft_n_fft = 2048;
    uint32_t stft_hop_length = 441;
    uint32_t stft_win_length = 2048;
    bool stft_normalized = false;
    bool zero_dc = true;
    uint32_t num_stems = 1;
    bool stereo = false;
    uint32_t sample_rate = 44100;
    uint32_t time_transformer_depth = 0;
    uint32_t freq_transformer_depth = 0;
    uint32_t linear_transformer_depth = 0;
    uint32_t mask_estimator_depth = 1;
    uint32_t dim_head = 64;
    uint32_t heads = 8;
    uint32_t mlp_expansion_factor = 4;
    bool skip_connection = false;
    uint32_t default_chunk_size = 352800;
    uint32_t default_num_overlap = 0;
    std::vector<int32_t> freqs_per_bands;
};

struct ConversionCancelled : std::runtime_error {
    ConversionCancelled() : std::runtime_error("conversion cancelled") {}
};

// convert_to_gguf.py's map_key_name and should_quantize, exactly.
std::string MapKeyName(const std::string& key);
bool ShouldQuantize(const std::string& gguf_name);

// Called after each written tensor with (done, total); return false to cancel (the converter
// then throws ConversionCancelled). Checked before the first tensor too.
using ConversionProgress = std::function<bool(size_t done, size_t total)>;

// Writes out_path (overwriting it). On any failure it throws (CheckpointError for the input,
// std::runtime_error otherwise) and leaves a partial file behind for the caller to delete.
void ConvertBsRoformerCheckpoint(const std::string& ckpt_path, const BsRoformerParams& params,
                                 const std::string& out_path, const ConversionProgress& progress);

}  // namespace stillwater::convert
