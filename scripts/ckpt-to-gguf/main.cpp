// Host build of the app's on-device checkpoint converter (app/src/main/cpp/convert/), to check it
// against BSRoformer.cpp's scripts/convert_to_gguf.py (see run.sh).
//
//   ckpt_to_gguf <model.ckpt> <params.txt> <out.gguf>
//
// params.txt: one `key=value` per line with the converter's hyper-parameters (the bs_roformer.*
// GGUF keys without the prefix; freqs_per_bands comma-separated); omitted keys keep the
// converter's defaults, as in BsRoformerParams.
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <sstream>
#include <string>

#include "bs_roformer_gguf.h"

using stillwater::convert::BsRoformerParams;

static bool ParseParams(const char* path, BsRoformerParams& p) {
    std::ifstream in(path);
    if (!in) return false;
    std::string line;
    while (std::getline(in, line)) {
        const size_t eq = line.find('=');
        if (line.empty() || line[0] == '#' || eq == std::string::npos) continue;
        const std::string key = line.substr(0, eq);
        const std::string value = line.substr(eq + 1);
        const uint32_t u = static_cast<uint32_t>(std::strtoul(value.c_str(), nullptr, 10));
        const bool b = value == "true";
        if (key == "dim") p.dim = u;
        else if (key == "depth") p.depth = u;
        else if (key == "stft_n_fft") p.stft_n_fft = u;
        else if (key == "stft_hop_length") p.stft_hop_length = u;
        else if (key == "stft_win_length") p.stft_win_length = u;
        else if (key == "stft_normalized") p.stft_normalized = b;
        else if (key == "zero_dc") p.zero_dc = b;
        else if (key == "num_stems") p.num_stems = u;
        else if (key == "stereo") p.stereo = b;
        else if (key == "sample_rate") p.sample_rate = u;
        else if (key == "time_transformer_depth") p.time_transformer_depth = u;
        else if (key == "freq_transformer_depth") p.freq_transformer_depth = u;
        else if (key == "linear_transformer_depth") p.linear_transformer_depth = u;
        else if (key == "mask_estimator_depth") p.mask_estimator_depth = u;
        else if (key == "dim_head") p.dim_head = u;
        else if (key == "heads") p.heads = u;
        else if (key == "mlp_expansion_factor") p.mlp_expansion_factor = u;
        else if (key == "skip_connection") p.skip_connection = b;
        else if (key == "default_chunk_size") p.default_chunk_size = u;
        else if (key == "default_num_overlap") p.default_num_overlap = u;
        else if (key == "freqs_per_bands") {
            std::stringstream ss(value);
            std::string item;
            while (std::getline(ss, item, ',')) p.freqs_per_bands.push_back(std::atoi(item.c_str()));
        } else {
            std::fprintf(stderr, "unknown parameter %s\n", key.c_str());
            return false;
        }
    }
    return true;
}

int main(int argc, char** argv) {
    if (argc != 4) {
        std::fprintf(stderr, "usage: %s <model.ckpt> <params.txt> <out.gguf>\n", argv[0]);
        return 2;
    }
    BsRoformerParams params;
    if (!ParseParams(argv[2], params)) {
        std::fprintf(stderr, "cannot read %s\n", argv[2]);
        return 2;
    }
    try {
        int last = -1;
        stillwater::convert::ConvertBsRoformerCheckpoint(argv[1], params, argv[3], [&](size_t done, size_t total) {
            const int pct = static_cast<int>(done * 100 / total);
            if (pct != last && pct % 10 == 0) std::fprintf(stderr, "%zu/%zu tensors\n", done, total);
            last = pct;
            return true;
        });
    } catch (const std::exception& e) {
        std::fprintf(stderr, "error: %s\n", e.what());
        return 1;
    }
    return 0;
}
