// Reads the tensor index of a PyTorch checkpoint (torch.save's zip format) without PyTorch:
// a zip central-directory reader (STORED entries only) and a small pickle VM that understands
// exactly what a state_dict of plain tensors uses. Tensor bytes stay in the file; read them with
// TorchCheckpoint::ReadTensor, one at a time. Pure C++17, no Android or ggml dependency, so it
// also builds on the host (scripts/ckpt-to-gguf/).
#pragma once

#include <cstdint>
#include <cstdio>
#include <stdexcept>
#include <string>
#include <unordered_map>
#include <vector>

namespace stillwater::convert {

// Thrown for anything the reader does not support or a malformed file; the message says what.
struct CheckpointError : std::runtime_error {
    using std::runtime_error::runtime_error;
};

enum class TorchDtype { kFloat32, kFloat16, kBFloat16 };

size_t ElementSize(TorchDtype dtype);

struct TorchTensor {
    std::string key;                // state_dict key, as stored
    TorchDtype dtype;
    std::string storage;            // storage key (zip entry <prefix>/data/<storage>)
    int64_t storage_offset = 0;     // in elements
    std::vector<int64_t> shape;     // PyTorch order (outermost first)
    int64_t numel() const;
};

class TorchCheckpoint {
public:
    // Opens the zip, parses data.pkl and checks every tensor against its storage entry.
    explicit TorchCheckpoint(const std::string& path);
    ~TorchCheckpoint();
    TorchCheckpoint(const TorchCheckpoint&) = delete;
    TorchCheckpoint& operator=(const TorchCheckpoint&) = delete;

    // The state_dict in pickle order (a top-level "state_dict" or "model" entry is unwrapped).
    const std::vector<TorchTensor>& tensors() const { return tensors_; }

    // Reads the tensor's raw little-endian elements (numel * ElementSize bytes) into out.
    void ReadTensor(const TorchTensor& tensor, std::vector<uint8_t>& out);

private:
    struct Entry {
        uint64_t local_header_offset = 0;
        uint64_t size = 0;
        uint64_t data_offset = 0;  // resolved lazily from the local header
    };

    void ReadCentralDirectory();
    const Entry& FindEntry(const std::string& name) const;
    uint64_t DataOffset(const std::string& name);
    void ReadAt(uint64_t offset, void* dst, size_t n);
    void ParsePickle(const std::vector<uint8_t>& pickle);

    std::FILE* file_ = nullptr;
    uint64_t file_size_ = 0;
    std::string prefix_;  // the archive's top folder, e.g. "archive" or "raw_checkpoint_inf"
    std::unordered_map<std::string, Entry> entries_;
    std::vector<TorchTensor> tensors_;
};

}  // namespace stillwater::convert
