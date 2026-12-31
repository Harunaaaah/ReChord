#pragma once
#include <cstdint>
#include <memory>
#include <string>
#include <vector>

/** How a method's own code looks, for deciding whether callers may hold a copy of it. */
struct MethodCode {
    uint32_t units;       // size in 16-bit code units, 0 when it has no code here
    bool always_throws;   // no way out but an exception
};

struct Caller {
    std::string referenced_class;  // the class the call names, which may be a subclass
    std::string class_name;
    std::string name;
    std::string signature;
    MethodCode code;
};

/**
 * Who calls what in a set of dex files.
 *
 * ART copies small methods into the code that calls them, and a copy made
 * before a hook never reaches it. Undoing that means recompiling the callers,
 * so they have to be known.
 */
class CallIndex {
public:
    /** Takes one classesN.dex. False when it is not a dex file this can read. */
    bool Add(std::vector<uint8_t> dex);
    /** `cls` and `signature` are descriptors: `Lcom/a/B;` and `(ILjava/lang/String;)V`. */
    bool Find(const std::string &cls, const std::string &name, const std::string &signature, MethodCode &out) const;
    std::vector<Caller> CallersOf(const std::string &name, const std::string &signature) const;

private:
    class Dex;
    std::vector<std::shared_ptr<Dex>> dexes_;
};
