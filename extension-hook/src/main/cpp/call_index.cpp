#include "call_index.h"

#include <algorithm>
#include <cstring>
#include <string_view>

namespace {

// Instruction sizes in code units, by opcode (dex format, "Dalvik bytecode").
constexpr uint8_t kUnits[256] = {
    1, 1, 2, 3, 1, 2, 3, 1, 2, 3, 1, 1, 1, 1, 1, 1,  // 00
    1, 1, 1, 2, 3, 2, 2, 3, 5, 2, 2, 3, 2, 1, 1, 2,  // 10
    2, 1, 2, 2, 3, 3, 3, 1, 1, 2, 3, 3, 3, 2, 2, 2,  // 20
    2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 1, 1,  // 30
    1, 1, 1, 1, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,  // 40
    2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,  // 50
    2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 3, 3,  // 60
    3, 3, 3, 1, 3, 3, 3, 3, 3, 1, 1, 1, 1, 1, 1, 1,  // 70
    1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,  // 80
    2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,  // 90
    2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,  // a0
    1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,  // b0
    1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,  // c0
    2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,  // d0
    2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,  // e0
    1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 4, 4, 3, 3, 2, 2,  // f0
};

bool IsInvoke(uint8_t op) { return (op >= 0x6e && op <= 0x72) || (op >= 0x74 && op <= 0x78); }
bool IsReturn(uint8_t op) { return op >= 0x0e && op <= 0x11; }

uint32_t Uleb(const uint8_t *&p, const uint8_t *end) {
    uint32_t value = 0;
    for (int shift = 0; p < end && shift < 35; shift += 7) {
        uint8_t b = *p++;
        value |= static_cast<uint32_t>(b & 0x7f) << shift;
        if ((b & 0x80) == 0) break;
    }
    return value;
}

}  // namespace

class CallIndex::Dex {
public:
    explicit Dex(std::vector<uint8_t> bytes) : data_(std::move(bytes)) {}

    bool Read() {
        if (data_.size() < 0x70 || memcmp(data_.data(), "dex\n", 4) != 0) return false;
        strings_ = Section(0x38, 4);
        types_ = Section(0x40, 4);
        protos_ = Section(0x48, 12);
        methods_ = Section(0x58, 8);
        classes_ = Section(0x60, 32);
        if (!strings_.ok || !types_.ok || !protos_.ok || !methods_.ok || !classes_.ok) return false;
        code_.resize(methods_.count);
        return ReadCalls();
    }

    uint32_t method_count() const { return methods_.count; }
    const MethodCode &code(uint32_t method) const { return code_[method]; }
    std::string_view ClassOf(uint32_t m) const { return Type(U16(methods_.at + m * 8)); }
    std::string_view NameOf(uint32_t m) const { return String(U32(methods_.at + m * 8 + 4)); }

    std::string SignatureOf(uint32_t m) const {
        uint32_t proto = U16(methods_.at + m * 8 + 2);
        if (proto >= protos_.count) return {};
        size_t at = protos_.at + proto * 12;
        std::string out = "(";
        if (uint32_t list = U32(at + 8); list != 0) {
            uint32_t size = U32(list);
            for (uint32_t i = 0; i < size && size < 256; i++) out += Type(U16(list + 4 + i * 2));
        }
        out += ')';
        out += Type(U32(at + 4));
        return out;
    }

    /** The methods whose code calls `callee`, each once. */
    template <class Fn>
    void EachCaller(uint32_t callee, Fn fn) const {
        for (uint32_t i = starts_[callee]; i < starts_[callee + 1]; i++) fn(callers_[i]);
    }

private:
    struct Table {
        uint32_t count = 0;
        size_t at = 0;
        bool ok = false;
    };

    Table Section(size_t header, size_t item) const {
        Table t{U32(header), U32(header + 4), false};
        t.ok = t.at + static_cast<uint64_t>(t.count) * item <= data_.size();
        return t;
    }
    // Out of range reads as zero, so a damaged file gives wrong names, not a crash.
    uint16_t U16(size_t at) const {
        uint16_t v = 0;
        if (at + 2 <= data_.size()) memcpy(&v, data_.data() + at, 2);
        return v;
    }
    uint32_t U32(size_t at) const {
        uint32_t v = 0;
        if (at + 4 <= data_.size()) memcpy(&v, data_.data() + at, 4);
        return v;
    }
    std::string_view String(uint32_t index) const {
        if (index >= strings_.count) return {};
        const uint8_t *end = data_.data() + data_.size();
        const uint8_t *p = data_.data() + std::min<size_t>(U32(strings_.at + index * 4), data_.size());
        Uleb(p, end);  // length in UTF-16 units, not needed
        const void *zero = memchr(p, 0, end - p);
        if (zero == nullptr) return {};
        return {reinterpret_cast<const char *>(p), static_cast<size_t>(static_cast<const uint8_t *>(zero) - p)};
    }
    std::string_view Type(uint32_t index) const {
        return index < types_.count ? String(U32(types_.at + index * 4)) : std::string_view{};
    }

    bool ReadCalls() {
        std::vector<std::pair<uint32_t, uint32_t>> calls;  // callee, caller
        const uint8_t *end = data_.data() + data_.size();
        for (uint32_t c = 0; c < classes_.count; c++) {
            uint32_t body = U32(classes_.at + c * 32 + 24);
            if (body == 0 || body >= data_.size()) continue;
            const uint8_t *p = data_.data() + body;
            uint32_t statics = Uleb(p, end), fields = Uleb(p, end), direct = Uleb(p, end), virtuals = Uleb(p, end);
            for (uint64_t i = 0; i < static_cast<uint64_t>(statics) + fields && p < end; i++) {
                Uleb(p, end);
                Uleb(p, end);
            }
            for (uint32_t count : {direct, virtuals}) {
                uint32_t method = 0;
                for (uint32_t i = 0; i < count && p < end; i++) {
                    method += Uleb(p, end);
                    Uleb(p, end);  // access flags
                    uint32_t code = Uleb(p, end);
                    if (code != 0 && method < methods_.count) ReadCode(method, code, calls);
                }
            }
        }
        // Grouped by callee: starts_[m]..starts_[m + 1] are the callers of m.
        starts_.assign(methods_.count + 1, 0);
        for (auto &call : calls) starts_[call.first + 1]++;
        for (uint32_t i = 0; i < methods_.count; i++) starts_[i + 1] += starts_[i];
        callers_.resize(calls.size());
        std::vector<uint32_t> next(starts_.begin(), starts_.end() - 1);
        for (auto &call : calls) callers_[next[call.first]++] = call.second;
        return true;
    }

    void ReadCode(uint32_t method, uint32_t at, std::vector<std::pair<uint32_t, uint32_t>> &calls) {
        uint32_t units = U32(at + 12);
        size_t base = static_cast<size_t>(at) + 16;
        if (base + static_cast<uint64_t>(units) * 2 > data_.size()) return;
        bool returns = false, throws = false;
        size_t first = calls.size();
        for (uint32_t i = 0; i < units;) {
            uint16_t word = U16(base + i * 2);
            uint8_t op = word & 0xff;
            if (op == 0 && word != 0) {  // switch and array tables sit between instructions
                uint32_t n = U16(base + (i + 1) * 2);
                if (word == 0x0100) i += n * 2 + 4;
                else if (word == 0x0200) i += n * 4 + 2;
                else if (word == 0x0300) i += (U32(base + (i + 2) * 2) * n + 1) / 2 + 4;
                else i += 1;
                continue;
            }
            if (IsInvoke(op)) {
                uint32_t callee = U16(base + (i + 1) * 2);
                bool seen = callee >= methods_.count;
                for (size_t k = first; !seen && k < calls.size(); k++) seen = calls[k].first == callee;
                if (!seen) calls.emplace_back(callee, method);
            }
            returns |= IsReturn(op);
            throws |= op == 0x27;
            i += kUnits[op];
        }
        code_[method] = {units, throws && !returns};
    }

    std::vector<uint8_t> data_;
    Table strings_, types_, protos_, methods_, classes_;
    std::vector<MethodCode> code_;
    std::vector<uint32_t> starts_, callers_;
};

bool CallIndex::Add(std::vector<uint8_t> bytes) {
    auto dex = std::make_shared<Dex>(std::move(bytes));
    if (!dex->Read()) return false;
    dexes_.push_back(std::move(dex));
    return true;
}

bool CallIndex::Find(const std::string &cls, const std::string &name, const std::string &signature,
                     MethodCode &out) const {
    for (auto &dex : dexes_) {
        for (uint32_t m = 0; m < dex->method_count(); m++) {
            if (dex->code(m).units == 0 || dex->NameOf(m) != name || dex->ClassOf(m) != cls) continue;
            if (dex->SignatureOf(m) != signature) continue;
            out = dex->code(m);
            return true;
        }
    }
    return false;
}

std::vector<Caller> CallIndex::CallersOf(const std::string &name, const std::string &signature) const {
    std::vector<Caller> out;
    for (auto &dex : dexes_) {
        for (uint32_t m = 0; m < dex->method_count(); m++) {
            if (dex->NameOf(m) != name || dex->SignatureOf(m) != signature) continue;
            dex->EachCaller(m, [&](uint32_t caller) {
                out.push_back({std::string(dex->ClassOf(m)), std::string(dex->ClassOf(caller)),
                               std::string(dex->NameOf(caller)), dex->SignatureOf(caller), dex->code(caller)});
            });
        }
    }
    return out;
}
