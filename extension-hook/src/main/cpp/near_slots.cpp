#include <sys/mman.h>
#include <unistd.h>

#include <algorithm>
#include <cinttypes>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <memory>
#include <utility>
#include <vector>

/**
 * On x86_64 a patched function jumps through an address kept within 2 GB of it.
 * Dobby finds room for that address by mapping over memory that looks unused,
 * which includes the space Android reserves in every app for WebView: once
 * WebView loads there, the address is gone and the next call crashes. The
 * linker sends Dobby's request here instead, and this only takes memory that
 * nothing holds.
 */
namespace {

/** The start of what Dobby expects back; it reads the address and nothing else. */
struct Chunk {
    void *address;
    size_t size;
};

uintptr_t page = 0;
size_t used = 0;

uintptr_t Distance(uintptr_t a, uintptr_t b) { return a > b ? a - b : b - a; }

bool Reaches(uintptr_t from, uintptr_t to, size_t range) {
    return Distance(from, to) + static_cast<uintptr_t>(sysconf(_SC_PAGESIZE)) < range;
}

/** Free stretches within reach of [position], as start and size, nearest first. */
std::vector<std::pair<uintptr_t, size_t>> GapsNear(uintptr_t position, size_t range) {
    std::vector<std::pair<uintptr_t, size_t>> gaps;
    std::unique_ptr<FILE, decltype(&fclose)> maps{fopen("/proc/self/maps", "re"), fclose};
    if (!maps) return gaps;
    char line[512];
    uintptr_t last = 0;
    bool fresh = true;
    while (fgets(line, sizeof line, maps.get()) != nullptr) {
        // The rest of a line longer than the buffer is not another line.
        bool starts = fresh;
        fresh = strchr(line, '\n') != nullptr;
        uintptr_t start, end;
        if (!starts || sscanf(line, "%" SCNxPTR "-%" SCNxPTR, &start, &end) != 2) continue;
        if (last != 0 && start > last && Reaches(last, position, range)) gaps.emplace_back(last, start - last);
        last = end;
    }
    std::sort(gaps.begin(), gaps.end(), [position](const auto &a, const auto &b) {
        return Distance(a.first, position) < Distance(b.first, position);
    });
    return gaps;
}

/** Without MAP_FIXED the address is only a wish, so nothing already there is replaced. */
uintptr_t MapNear(uintptr_t position, size_t range) {
    auto size = static_cast<size_t>(sysconf(_SC_PAGESIZE));
    for (auto [start, room] : GapsNear(position, range)) {
        if (room < size) continue;
        void *got = mmap(reinterpret_cast<void *>(start), size, PROT_READ | PROT_WRITE,
                         MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        if (got == MAP_FAILED) continue;
        if (Reaches(reinterpret_cast<uintptr_t>(got), position, range)) {
            return reinterpret_cast<uintptr_t>(got);
        }
        munmap(got, size);
    }
    return 0;
}

}  // namespace

/** NearMemoryArena::AllocateDataChunk(addr_t position, size_t range, int size). */
extern "C" __attribute__((visibility("hidden"))) void *
__wrap__ZN15NearMemoryArena17AllocateDataChunkEmmi(uintptr_t position, size_t range, int size) {
    // Never freed: a patch stays in place for as long as the app runs.
    auto needed = (static_cast<size_t>(size) + 7) & ~static_cast<size_t>(7);
    if (page == 0 || used + needed > static_cast<size_t>(sysconf(_SC_PAGESIZE)) ||
        !Reaches(page, position, range)) {
        uintptr_t fresh = MapNear(position, range);
        if (fresh == 0) return nullptr;
        page = fresh;
        used = 0;
    }
    auto *chunk = new Chunk{reinterpret_cast<void *>(page + used), needed};
    used += needed;
    return chunk;
}
