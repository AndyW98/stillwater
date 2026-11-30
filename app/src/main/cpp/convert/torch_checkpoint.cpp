// 64-bit file offsets on 32-bit ABIs too (fseeko/ftello take off_t). Must come before any include.
#ifndef _FILE_OFFSET_BITS
#define _FILE_OFFSET_BITS 64
#endif

#include "torch_checkpoint.h"

#include <sys/types.h>

#include <algorithm>
#include <cerrno>
#include <cstring>
#include <map>
#include <memory>
#include <utility>

namespace stillwater::convert {

namespace {

uint16_t U16(const uint8_t* p) { return static_cast<uint16_t>(p[0] | (p[1] << 8)); }
uint32_t U32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) | (static_cast<uint32_t>(p[3]) << 24);
}
uint64_t U64(const uint8_t* p) { return U32(p) | (static_cast<uint64_t>(U32(p + 4)) << 32); }

[[noreturn]] void Fail(const std::string& message) { throw CheckpointError(message); }

// ---- Pickle values ----------------------------------------------------------------------------

struct Value;
using ValuePtr = std::shared_ptr<Value>;

struct Value {
    enum class Kind { kNone, kBool, kInt, kFloat, kString, kTuple, kList, kDict, kGlobal, kStorage, kTensor };
    Kind kind = Kind::kNone;
    bool b = false;
    int64_t i = 0;
    double f = 0;
    std::string s;     // string; global "module.name"; storage key
    std::vector<ValuePtr> items;                         // tuple, list
    std::vector<std::pair<ValuePtr, ValuePtr>> entries;  // dict, in insertion order
    TorchDtype dtype = TorchDtype::kFloat32;             // storage
    int64_t numel = 0;                                   // storage
    TorchTensor tensor;                                  // tensor
};

ValuePtr Make(Value::Kind kind) {
    auto v = std::make_shared<Value>();
    v->kind = kind;
    return v;
}

const char* KindName(Value::Kind kind) {
    switch (kind) {
        case Value::Kind::kNone: return "None";
        case Value::Kind::kBool: return "bool";
        case Value::Kind::kInt: return "int";
        case Value::Kind::kFloat: return "float";
        case Value::Kind::kString: return "str";
        case Value::Kind::kTuple: return "tuple";
        case Value::Kind::kList: return "list";
        case Value::Kind::kDict: return "dict";
        case Value::Kind::kGlobal: return "global";
        case Value::Kind::kStorage: return "storage";
        case Value::Kind::kTensor: return "tensor";
    }
    return "?";
}

void Expect(const ValuePtr& v, Value::Kind kind, const char* what) {
    if (v->kind != kind) {
        Fail(std::string("checkpoint pickle: ") + what + " is a " + KindName(v->kind) + ", expected " +
             KindName(kind));
    }
}

bool StorageDtype(const std::string& global, TorchDtype& out) {
    if (global == "torch.FloatStorage") { out = TorchDtype::kFloat32; return true; }
    if (global == "torch.HalfStorage") { out = TorchDtype::kFloat16; return true; }
    if (global == "torch.BFloat16Storage") { out = TorchDtype::kBFloat16; return true; }
    return false;
}

// A minimal pickle VM: exactly the opcodes and globals torch.save uses for a state_dict of
// float32/float16/bfloat16 tensors. Anything else stops with a clear message, so an unexpected
// file fails instead of being misread. Nothing is ever executed: globals are names only.
class Unpickler {
public:
    explicit Unpickler(const std::vector<uint8_t>& data) : data_(data) {}

    ValuePtr Run() {
        while (true) {
            const uint8_t op = Byte();
            switch (op) {
                case 0x80: Byte(); break;                       // PROTO
                case 0x95: Bytes(8); break;                     // FRAME (protocol 4)
                case 'c': {                                     // GLOBAL
                    std::string module = Line();
                    std::string name = Line();
                    auto v = Make(Value::Kind::kGlobal);
                    v->s = module + "." + name;
                    Push(v);
                    break;
                }
                case 'q': Memo(Byte()); break;                  // BINPUT
                case 'r': Memo(U32(Bytes(4))); break;           // LONG_BINPUT
                case 0x94: Memo(static_cast<uint32_t>(memo_.size())); break;  // MEMOIZE
                case 'h': Push(Get(Byte())); break;             // BINGET
                case 'j': Push(Get(U32(Bytes(4)))); break;      // LONG_BINGET
                case ')': Push(Make(Value::Kind::kTuple)); break;  // EMPTY_TUPLE
                case '}': Push(Make(Value::Kind::kDict)); break;   // EMPTY_DICT
                case ']': Push(Make(Value::Kind::kList)); break;   // EMPTY_LIST
                case '(': marks_.push_back(stack_.size()); break;  // MARK
                case 't': {                                     // TUPLE
                    auto v = Make(Value::Kind::kTuple);
                    v->items = PopToMark();
                    Push(v);
                    break;
                }
                case 0x85: case 0x86: case 0x87: {              // TUPLE1..3
                    const size_t n = op - 0x84;
                    if (stack_.size() < n) Fail("checkpoint pickle: stack underflow");
                    auto v = Make(Value::Kind::kTuple);
                    v->items.assign(stack_.end() - n, stack_.end());
                    stack_.resize(stack_.size() - n);
                    Push(v);
                    break;
                }
                case 'a': {                                     // APPEND
                    ValuePtr item = Pop();
                    ValuePtr list = Top();
                    Expect(list, Value::Kind::kList, "APPEND target");
                    list->items.push_back(item);
                    break;
                }
                case 'e': {                                     // APPENDS
                    auto items = PopToMark();
                    ValuePtr list = Top();
                    Expect(list, Value::Kind::kList, "APPENDS target");
                    list->items.insert(list->items.end(), items.begin(), items.end());
                    break;
                }
                case 's': {                                     // SETITEM
                    ValuePtr value = Pop();
                    ValuePtr key = Pop();
                    ValuePtr dict = Top();
                    Expect(dict, Value::Kind::kDict, "SETITEM target");
                    SetItem(*dict, key, value);
                    break;
                }
                case 'u': {                                     // SETITEMS
                    auto items = PopToMark();
                    if (items.size() % 2 != 0) Fail("checkpoint pickle: odd SETITEMS");
                    ValuePtr dict = Top();
                    Expect(dict, Value::Kind::kDict, "SETITEMS target");
                    for (size_t k = 0; k < items.size(); k += 2) SetItem(*dict, items[k], items[k + 1]);
                    break;
                }
                case 'X': {                                     // BINUNICODE
                    const uint32_t n = U32(Bytes(4));
                    PushString(n);
                    break;
                }
                case 0x8c: PushString(Byte()); break;           // SHORT_BINUNICODE
                case 'J': {                                     // BININT
                    auto v = Make(Value::Kind::kInt);
                    v->i = static_cast<int32_t>(U32(Bytes(4)));
                    Push(v);
                    break;
                }
                case 'K': PushInt(Byte()); break;               // BININT1
                case 'M': PushInt(U16(Bytes(2))); break;        // BININT2
                case 0x8a: {                                    // LONG1
                    const uint8_t n = Byte();
                    if (n > 8) Fail("checkpoint pickle: integer too large");
                    const uint8_t* p = Bytes(n);
                    uint64_t u = 0;
                    for (uint8_t k = 0; k < n; ++k) u |= static_cast<uint64_t>(p[k]) << (8 * k);
                    if (n > 0 && n < 8 && (p[n - 1] & 0x80)) u |= ~uint64_t{0} << (8 * n);  // sign
                    PushInt(static_cast<int64_t>(u));
                    break;
                }
                case 'G': {                                     // BINFLOAT (big-endian)
                    const uint8_t* p = Bytes(8);
                    uint64_t u = 0;
                    for (int k = 0; k < 8; ++k) u = (u << 8) | p[k];
                    auto v = Make(Value::Kind::kFloat);
                    std::memcpy(&v->f, &u, sizeof(u));
                    Push(v);
                    break;
                }
                case 'N': Push(Make(Value::Kind::kNone)); break;   // NONE
                case 0x88: case 0x89: {                         // NEWTRUE, NEWFALSE
                    auto v = Make(Value::Kind::kBool);
                    v->b = op == 0x88;
                    Push(v);
                    break;
                }
                case 'Q': Push(PersistentLoad(Pop())); break;   // BINPERSID
                case 'R': {                                     // REDUCE
                    ValuePtr args = Pop();
                    ValuePtr callable = Pop();
                    Push(Reduce(callable, args));
                    break;
                }
                case 'b': {                                     // BUILD
                    Pop();  // state: only OrderedDict's _metadata attribute is expected; unused
                    if (Top()->kind != Value::Kind::kDict && Top()->kind != Value::Kind::kTensor) {
                        Fail(std::string("checkpoint pickle: BUILD on a ") + KindName(Top()->kind));
                    }
                    break;
                }
                case '.': {                                     // STOP
                    if (stack_.size() != 1) Fail("checkpoint pickle: bad stack at STOP");
                    return stack_.back();
                }
                default: {
                    char hex[8];
                    std::snprintf(hex, sizeof(hex), "0x%02x", op);
                    Fail(std::string("checkpoint pickle: unsupported opcode ") + hex + " at byte " +
                         std::to_string(pos_ - 1));
                }
            }
        }
    }

private:
    uint8_t Byte() { return *Bytes(1); }
    const uint8_t* Bytes(size_t n) {
        if (n > data_.size() - pos_) Fail("checkpoint pickle: truncated");
        const uint8_t* p = data_.data() + pos_;
        pos_ += n;
        return p;
    }
    std::string Line() {
        std::string out;
        while (true) {
            const char c = static_cast<char>(Byte());
            if (c == '\n') return out;
            out.push_back(c);
        }
    }
    void Push(ValuePtr v) { stack_.push_back(std::move(v)); }
    void PushInt(int64_t i) {
        auto v = Make(Value::Kind::kInt);
        v->i = i;
        Push(v);
    }
    void PushString(size_t n) {
        auto v = Make(Value::Kind::kString);
        const uint8_t* p = Bytes(n);
        v->s.assign(reinterpret_cast<const char*>(p), n);
        Push(v);
    }
    ValuePtr Pop() {
        if (stack_.empty() || (!marks_.empty() && stack_.size() <= marks_.back())) {
            Fail("checkpoint pickle: stack underflow");
        }
        ValuePtr v = std::move(stack_.back());
        stack_.pop_back();
        return v;
    }
    ValuePtr Top() {
        if (stack_.empty()) Fail("checkpoint pickle: stack underflow");
        return stack_.back();
    }
    std::vector<ValuePtr> PopToMark() {
        if (marks_.empty()) Fail("checkpoint pickle: no MARK");
        const size_t mark = marks_.back();
        marks_.pop_back();
        std::vector<ValuePtr> items(stack_.begin() + static_cast<std::ptrdiff_t>(mark), stack_.end());
        stack_.resize(mark);
        return items;
    }
    void Memo(uint32_t index) { memo_[index] = Top(); }
    ValuePtr Get(uint32_t index) {
        auto it = memo_.find(index);
        if (it == memo_.end()) Fail("checkpoint pickle: missing memo entry");
        return it->second;
    }

    static void SetItem(Value& dict, const ValuePtr& key, const ValuePtr& value) {
        // Keys are strings in a state_dict (and in its _metadata, which is never read).
        if (key->kind == Value::Kind::kString) {
            for (auto& entry : dict.entries) {
                if (entry.first->kind == Value::Kind::kString && entry.first->s == key->s) {
                    entry.second = value;
                    return;
                }
            }
        }
        dict.entries.emplace_back(key, value);
    }

    // ('storage', <torch.XStorage>, key, location, numel)
    static ValuePtr PersistentLoad(const ValuePtr& pid) {
        Expect(pid, Value::Kind::kTuple, "persistent id");
        if (pid->items.size() != 5 || pid->items[0]->kind != Value::Kind::kString ||
            pid->items[0]->s != "storage") {
            Fail("checkpoint pickle: unsupported persistent id");
        }
        Expect(pid->items[1], Value::Kind::kGlobal, "storage type");
        auto v = Make(Value::Kind::kStorage);
        if (!StorageDtype(pid->items[1]->s, v->dtype)) {
            Fail("checkpoint: unsupported tensor type " + pid->items[1]->s +
                 " (only float32, float16 and bfloat16 are supported)");
        }
        Expect(pid->items[2], Value::Kind::kString, "storage key");
        Expect(pid->items[4], Value::Kind::kInt, "storage size");
        v->s = pid->items[2]->s;
        v->numel = pid->items[4]->i;
        return v;
    }

    static ValuePtr Reduce(const ValuePtr& callable, const ValuePtr& args) {
        Expect(callable, Value::Kind::kGlobal, "REDUCE callable");
        Expect(args, Value::Kind::kTuple, "REDUCE arguments");
        if (callable->s == "collections.OrderedDict") {
            if (!args->items.empty()) Fail("checkpoint pickle: OrderedDict with arguments");
            return Make(Value::Kind::kDict);
        }
        if (callable->s == "torch._utils._rebuild_tensor_v2") {
            // (storage, storage_offset, size, stride, requires_grad, backward_hooks[, metadata])
            if (args->items.size() < 6) Fail("checkpoint pickle: short _rebuild_tensor_v2 call");
            const ValuePtr& storage = args->items[0];
            Expect(storage, Value::Kind::kStorage, "tensor storage");
            Expect(args->items[1], Value::Kind::kInt, "tensor storage offset");
            Expect(args->items[2], Value::Kind::kTuple, "tensor size");
            Expect(args->items[3], Value::Kind::kTuple, "tensor stride");
            const auto& size = args->items[2]->items;
            const auto& stride = args->items[3]->items;
            if (size.size() != stride.size()) Fail("checkpoint pickle: size/stride rank mismatch");
            auto v = Make(Value::Kind::kTensor);
            TorchTensor& t = v->tensor;
            t.dtype = storage->dtype;
            t.storage = storage->s;
            t.storage_offset = args->items[1]->i;
            // Row-major contiguity: the converter copies the bytes as they are.
            int64_t expected = 1;
            for (size_t k = size.size(); k-- > 0;) {
                Expect(size[k], Value::Kind::kInt, "tensor dimension");
                Expect(stride[k], Value::Kind::kInt, "tensor stride");
                if (size[k]->i < 0) Fail("checkpoint pickle: negative tensor dimension");
                if (size[k]->i != 1 && stride[k]->i != expected) {
                    Fail("checkpoint: non-contiguous tensor (strides are not row-major)");
                }
                expected *= size[k]->i;
            }
            for (const auto& d : size) t.shape.push_back(d->i);
            if (t.storage_offset < 0 || t.storage_offset + t.numel() > storage->numel) {
                Fail("checkpoint: tensor lies outside its storage");
            }
            return v;
        }
        Fail("checkpoint pickle: unsupported global " + callable->s);
    }

    const std::vector<uint8_t>& data_;
    size_t pos_ = 0;
    std::vector<ValuePtr> stack_;
    std::vector<size_t> marks_;
    std::map<uint32_t, ValuePtr> memo_;
};

}  // namespace

size_t ElementSize(TorchDtype dtype) { return dtype == TorchDtype::kFloat32 ? 4 : 2; }

int64_t TorchTensor::numel() const {
    int64_t n = 1;
    for (int64_t d : shape) n *= d;
    return n;
}

TorchCheckpoint::TorchCheckpoint(const std::string& path) {
    file_ = std::fopen(path.c_str(), "rb");
    if (file_ == nullptr) Fail("cannot open checkpoint " + path + ": " + std::strerror(errno));
    try {
        if (fseeko(file_, 0, SEEK_END) != 0) Fail("cannot seek in checkpoint");
        file_size_ = static_cast<uint64_t>(ftello(file_));
        ReadCentralDirectory();

        // The pickle index: "<prefix>/data.pkl", the only data.pkl in the archive.
        std::string pkl;
        for (const auto& [name, entry] : entries_) {
            const size_t slash = name.find('/');
            if (slash != std::string::npos && name.compare(slash, std::string::npos, "/data.pkl") == 0) {
                if (!pkl.empty()) Fail("checkpoint has more than one data.pkl");
                pkl = name;
                prefix_ = name.substr(0, slash);
            }
        }
        if (pkl.empty()) Fail("not a PyTorch checkpoint (no data.pkl in the archive)");

        auto byteorder = entries_.find(prefix_ + "/byteorder");
        if (byteorder != entries_.end()) {
            std::vector<uint8_t> order(static_cast<size_t>(byteorder->second.size));
            ReadAt(DataOffset(byteorder->first), order.data(), order.size());
            if (std::string(order.begin(), order.end()) != "little") {
                Fail("checkpoint was saved big-endian; only little-endian is supported");
            }
        }

        const Entry& pkl_entry = FindEntry(pkl);
        if (pkl_entry.size > (64u << 20)) Fail("checkpoint index (data.pkl) is unexpectedly large");
        std::vector<uint8_t> pickle(static_cast<size_t>(pkl_entry.size));
        ReadAt(DataOffset(pkl), pickle.data(), pickle.size());
        ParsePickle(pickle);
    } catch (...) {
        std::fclose(file_);
        file_ = nullptr;
        throw;
    }
}

TorchCheckpoint::~TorchCheckpoint() {
    if (file_ != nullptr) std::fclose(file_);
}

void TorchCheckpoint::ReadAt(uint64_t offset, void* dst, size_t n) {
    if (offset > file_size_ || n > file_size_ - offset) Fail("checkpoint is truncated");
    if (fseeko(file_, static_cast<off_t>(offset), SEEK_SET) != 0 || std::fread(dst, 1, n, file_) != n) {
        Fail("cannot read checkpoint");
    }
}

void TorchCheckpoint::ReadCentralDirectory() {
    // End of central directory: in the last 22 + 65535 bytes.
    const uint64_t tail_size = std::min<uint64_t>(file_size_, 22 + 65535);
    std::vector<uint8_t> tail(static_cast<size_t>(tail_size));
    ReadAt(file_size_ - tail_size, tail.data(), tail.size());
    int64_t eocd = -1;
    for (int64_t k = static_cast<int64_t>(tail_size) - 22; k >= 0; --k) {
        if (U32(&tail[static_cast<size_t>(k)]) == 0x06054b50) {
            eocd = k;
            break;
        }
    }
    if (eocd < 0) Fail("not a PyTorch checkpoint (not a zip archive)");
    const uint8_t* e = &tail[static_cast<size_t>(eocd)];
    uint64_t count = U16(e + 10);
    uint64_t cd_size = U32(e + 12);
    uint64_t cd_offset = U32(e + 16);
    if (U16(e + 4) != 0 || U16(e + 6) != 0) Fail("multi-part zip archives are not supported");

    if (count == 0xFFFF || cd_size == 0xFFFFFFFFu || cd_offset == 0xFFFFFFFFu) {
        // Zip64: the locator sits right before the classic record.
        const uint64_t eocd_abs = file_size_ - tail_size + static_cast<uint64_t>(eocd);
        if (eocd_abs < 20) Fail("checkpoint zip: missing Zip64 locator");
        uint8_t loc[20];
        ReadAt(eocd_abs - 20, loc, sizeof(loc));
        if (U32(loc) != 0x07064b50) Fail("checkpoint zip: missing Zip64 locator");
        uint8_t rec[56];
        ReadAt(U64(loc + 8), rec, sizeof(rec));
        if (U32(rec) != 0x06064b50) Fail("checkpoint zip: bad Zip64 end record");
        count = U64(rec + 32);
        cd_size = U64(rec + 40);
        cd_offset = U64(rec + 48);
    }
    if (cd_size > (256u << 20)) Fail("checkpoint zip: central directory is unexpectedly large");

    std::vector<uint8_t> cd(static_cast<size_t>(cd_size));
    ReadAt(cd_offset, cd.data(), cd.size());
    size_t pos = 0;
    for (uint64_t n = 0; n < count; ++n) {
        if (cd.size() - pos < 46 || U32(&cd[pos]) != 0x02014b50) Fail("checkpoint zip: bad central directory");
        const uint8_t* h = &cd[pos];
        const uint16_t flags = U16(h + 8);
        const uint16_t method = U16(h + 10);
        uint64_t compressed = U32(h + 20);
        uint64_t size = U32(h + 24);
        const uint16_t name_len = U16(h + 28);
        const uint16_t extra_len = U16(h + 30);
        const uint16_t comment_len = U16(h + 32);
        uint64_t local = U32(h + 42);
        if (cd.size() - pos < 46u + name_len + extra_len + comment_len) Fail("checkpoint zip: bad central directory");
        std::string name(reinterpret_cast<const char*>(h + 46), name_len);

        // Zip64 extended information: the 64-bit values of the fields saturated above, in order.
        const uint8_t* x = h + 46 + name_len;
        for (size_t k = 0; k + 4 <= extra_len;) {
            const uint16_t id = U16(x + k);
            const uint16_t len = U16(x + k + 2);
            if (k + 4 + len > extra_len) break;
            if (id == 0x0001) {
                const uint8_t* v = x + k + 4;
                size_t used = 0;
                auto take = [&](uint64_t& field) {
                    if (used + 8 > len) Fail("checkpoint zip: bad Zip64 field");
                    field = U64(v + used);
                    used += 8;
                };
                if (size == 0xFFFFFFFFu) take(size);
                if (compressed == 0xFFFFFFFFu) take(compressed);
                if (local == 0xFFFFFFFFu) take(local);
            }
            k += 4u + len;
        }

        if (flags & 0x1) Fail("checkpoint zip: encrypted entry " + name);
        if (method != 0 || compressed != size) {
            Fail("checkpoint zip: entry " + name + " is compressed (method " + std::to_string(method) +
                 "); only uncompressed (stored) checkpoints are supported");
        }
        entries_[name] = Entry{local, size, 0};
        pos += 46u + name_len + extra_len + comment_len;
    }
}

const TorchCheckpoint::Entry& TorchCheckpoint::FindEntry(const std::string& name) const {
    auto it = entries_.find(name);
    if (it == entries_.end()) Fail("checkpoint is missing " + name);
    return it->second;
}

uint64_t TorchCheckpoint::DataOffset(const std::string& name) {
    auto it = entries_.find(name);
    if (it == entries_.end()) Fail("checkpoint is missing " + name);
    Entry& entry = it->second;
    if (entry.data_offset == 0) {
        uint8_t h[30];
        ReadAt(entry.local_header_offset, h, sizeof(h));
        if (U32(h) != 0x04034b50) Fail("checkpoint zip: bad local header for " + name);
        entry.data_offset = entry.local_header_offset + 30 + U16(h + 26) + U16(h + 28);
        if (entry.data_offset > file_size_ || entry.size > file_size_ - entry.data_offset) {
            Fail("checkpoint is truncated");
        }
    }
    return entry.data_offset;
}

void TorchCheckpoint::ParsePickle(const std::vector<uint8_t>& pickle) {
    ValuePtr root = Unpickler(pickle).Run();
    Expect(root, Value::Kind::kDict, "checkpoint top level");
    // Like the reference converter: a "state_dict" entry, else a "model" entry, else the top level.
    for (const char* wrapper : {"state_dict", "model"}) {
        bool found = false;
        for (const auto& [key, value] : root->entries) {
            if (key->kind == Value::Kind::kString && key->s == wrapper) {
                Expect(value, Value::Kind::kDict, wrapper);
                root = value;
                found = true;
                break;
            }
        }
        if (found) break;
    }
    for (const auto& [key, value] : root->entries) {
        Expect(key, Value::Kind::kString, "state_dict key");
        if (value->kind != Value::Kind::kTensor) {
            Fail("checkpoint: state_dict entry " + key->s + " is a " + KindName(value->kind) + ", not a tensor");
        }
        TorchTensor t = value->tensor;
        t.key = key->s;
        const Entry& storage = FindEntry(prefix_ + "/data/" + t.storage);
        const uint64_t end = static_cast<uint64_t>(t.storage_offset + t.numel()) * ElementSize(t.dtype);
        if (end > storage.size) Fail("checkpoint: tensor " + t.key + " is larger than its storage");
        tensors_.push_back(std::move(t));
    }
    if (tensors_.empty()) Fail("checkpoint has no tensors");
}

void TorchCheckpoint::ReadTensor(const TorchTensor& tensor, std::vector<uint8_t>& out) {
    const std::string name = prefix_ + "/data/" + tensor.storage;
    const uint64_t offset = DataOffset(name) + static_cast<uint64_t>(tensor.storage_offset) * ElementSize(tensor.dtype);
    out.resize(static_cast<size_t>(tensor.numel()) * ElementSize(tensor.dtype));
    ReadAt(offset, out.data(), out.size());
}

}  // namespace stillwater::convert
