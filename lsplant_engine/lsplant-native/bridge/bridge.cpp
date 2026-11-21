// JNI glue: LSPlant backend for the PixelExtraParts Xposed-compat shim.
//
// Java peer: org.pixel.customparts.manager.lsplant.LsplantBridge
//   private static native boolean nativeInit();
//   private static native Object nativeDoHook(Object target, Object hooker, Object callback);
//   private static native void nativeDeoptimize(Object method);
//
// This library is glue only: it does NOT link LSPlant/Dobby at build time
// (no DT_NEEDED on them). At runtime it binds to an ALREADY-LOADED engine
// first (Vector/LSPosed zygisk lib exports the LSPlant + Dobby entry points),
// and only if none is present it loads our own /system prebuilts. This avoids
// merging two LSPlant/Dobby cores into one process — the native conflict.
#include <jni.h>

#include <string>
#include <string_view>
#include <vector>
#include <mutex>

#include <dlfcn.h>
#include <link.h>

#include "art_elf.h"
#include "dobby.h"
#include <android/log.h>
#include "lsplant.hpp"

namespace {

// Mangled LSPlant entry points (inline namespace v2 — must match the
// engine we bind to; both ours and Vector v2.2 export exactly these).
constexpr const char* kSymInit =
    "_ZN7lsplant2v24InitEP7_JNIEnvRKNS0_8InitInfoE";
constexpr const char* kSymHook =
    "_ZN7lsplant2v24HookEP7_JNIEnvP8_jobjectS4_S4_";
constexpr const char* kSymUnHook =
    "_ZN7lsplant2v26UnHookEP7_JNIEnvP8_jobject";
constexpr const char* kSymDeoptimize =
    "_ZN7lsplant2v210DeoptimizeEP7_JNIEnvP8_jobject";
constexpr const char* kSymDobbyHook = "DobbyHook";
constexpr const char* kSymDobbyDestroy = "DobbyDestroy";

struct EngineApi {
    void* handle = nullptr;
    std::string origin;
    bool foreign = false;
    bool (*Init)(JNIEnv*, const lsplant::InitInfo&) = nullptr;
    jobject (*Hook)(JNIEnv*, jobject, jobject, jobject) = nullptr;
    bool (*UnHook)(JNIEnv*, jobject) = nullptr;
    void (*Deoptimize)(JNIEnv*, jobject) = nullptr;
    int (*DobbyHook)(void*, void*, void**) = nullptr;
    int (*DobbyDestroy)(void*) = nullptr;

    bool validOwn() const {
        return handle && Init && Hook && UnHook && Deoptimize && DobbyHook && DobbyDestroy;
    }
    // Foreign engines (Vector/LSPosed) are usable through Hook/UnHook/
    // Deoptimize alone: we never call Init/Dobby* on a foreign core
    // (its owner already initialized it). Hidden/stripped Dobby or Init
    // symbols must NOT fail the bind.
    bool validForeign() const {
        return handle && Hook && UnHook && Deoptimize;
    }
    bool valid() const { return validOwn(); }
};

enum class ForeignState : int {
    NONE = 0,              // no foreign engine seen in this process
    BOUND = 1,             // bound to a usable foreign engine (3+ symbols)
    DETECTED_UNUSABLE = 2  // foreign Xposed/LSPlant traces present but the
                           // entry points are hidden/stripped: loading our
                           // own engine would double-hook ART -> stand down
};

std::mutex g_engineMutex;
EngineApi g_engine;
ForeignState g_foreignState = ForeignState::NONE;

bool BindHandle(void* handle, const char* origin, bool foreign, EngineApi& out) {
    EngineApi api;
    api.handle = handle;
    api.origin = origin ? origin : "?";
    api.foreign = foreign;
    api.Init = reinterpret_cast<decltype(api.Init)>(dlsym(handle, kSymInit));
    api.Hook = reinterpret_cast<decltype(api.Hook)>(dlsym(handle, kSymHook));
    api.UnHook = reinterpret_cast<decltype(api.UnHook)>(dlsym(handle, kSymUnHook));
    api.Deoptimize =
        reinterpret_cast<decltype(api.Deoptimize)>(dlsym(handle, kSymDeoptimize));
    api.DobbyHook =
        reinterpret_cast<decltype(api.DobbyHook)>(dlsym(handle, kSymDobbyHook));
    api.DobbyDestroy = reinterpret_cast<decltype(api.DobbyDestroy)>(
        dlsym(handle, kSymDobbyDestroy));
    // Foreign engines bind on Hook/UnHook/Deoptimize alone (PR1) —
    // Init/Dobby* are never called on a foreign core.
    if (foreign ? !api.validForeign() : !api.validOwn()) {
        return false;
    }
    out = api;
    return true;
}

bool IsOwnLib(std::string_view path) {
    // Our prebuilts ship under /system; anything already loaded from there
    // is ours (or platform) — never treat it as a foreign engine.
    if (path.substr(0, 8) == "/system/") return true;
    auto base = path.substr(path.find_last_of('/') + 1);
    return base == "liblsplant.so" || base == "libdobby.so" ||
           base == "liblspbridge.so" || base == "libc++_shared.so";
}

int CollectCb(dl_phdr_info* info, size_t, void* data) {
    if (info && info->dlpi_name && info->dlpi_name[0] != '\0') {
        static_cast<std::vector<std::string>*>(data)->emplace_back(info->dlpi_name);
    }
    return 0;
}

// ---- In-memory ELF symbol lookup --------------------------------------
// Zygisk loaders (zygisksu) may map the engine manually, outside the
// dynamic loader: present in /proc/self/maps but absent from
// dl_iterate_phdr, and dlopen(path) may fail. Resolve the entry points by
// parsing the mapped ELF. All reads go through /proc/self/mem with pread:
// a direct pointer dereference of a guard/unmapped page would SIGSEGV the
// process (observed SEGV_ACCERR in launcher), pread just returns an error.

#include <elf.h>
#include <fcntl.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <sys/stat.h>

struct MapsRange {
    uintptr_t start = 0;
    uintptr_t end = 0;
};

// Safe foreign-memory reads WITHOUT signals (PR1: no more process-wide
// sigaction(SIGSEGV/SIGBUS) — it raced ART's FaultManager on JIT/GC
// threads). Two layers:
//  1. RangeReadable(): the [addr, addr+len) range must sit inside readable
//     segments of /proc/self/maps (captured per probe).
//  2. Pipe read: write() FROM the candidate address into a pipe — the
//     kernel validates the source and returns EFAULT instead of faulting us
//     — then read() the bytes back out. Chunks of 4K keep pipe atomicity.
//
// PR1-fixup (F4): RAII per-probe object. FDs are closed in the destructor
// (no process-lifetime leak); any short/failed write invalidates the pipe
// so no stale bytes can corrupt the next read.
struct ProbeIO {
    int rd = -1;
    int wr = -1;
    bool broken = false;
    std::vector<MapsRange> ranges;

    ProbeIO() = default;
    ProbeIO(const ProbeIO&) = delete;
    ProbeIO& operator=(const ProbeIO&) = delete;

    ~ProbeIO() {
        if (rd >= 0) close(rd);
        if (wr >= 0) close(wr);
    }

    bool ensure() {
        if (broken) return false;
        if (rd >= 0) return true;
        FILE* f = fopen("/proc/self/maps", "r");
        if (!f) return false;
        char line[1024];
        while (fgets(line, sizeof(line), f)) {
            uintptr_t start = 0, end = 0;
            char perms[5] = "";
            if (sscanf(line, "%lx-%lx %4s", &start, &end, perms) < 3) continue;
            if (perms[0] != 'r' || end <= start) continue;
            ranges.push_back(MapsRange{start, end});
        }
        fclose(f);
        if (ranges.empty()) return false;
        int fds[2];
        if (pipe2(fds, O_CLOEXEC | O_NONBLOCK) != 0) return false;
        rd = fds[0];
        wr = fds[1];
        return true;
    }

    void invalidate() {
        broken = true;
        if (rd >= 0) { close(rd); rd = -1; }
        if (wr >= 0) { close(wr); wr = -1; }
        ranges.clear();
    }

    bool readable(uintptr_t addr, size_t len) const {
        if (len == 0 || len > (1u << 20)) return false;
        if (addr + len < addr) return false;  // overflow
        uintptr_t need = addr + len;
        for (const auto& r : ranges) {
            if (addr >= r.start && need <= r.end) return true;
        }
        return false;
    }

    bool read(uintptr_t addr, void* buf, size_t len) {
        if (buf == nullptr || broken) return false;
        if (!ensure()) return false;
        if (!readable(addr, len)) return false;
        size_t off = 0;
        while (off < len) {
            size_t chunk = len - off;
            if (chunk > 4096) chunk = 4096;
            // The kernel copies FROM addr: EFAULT/EAGAIN instead of SIGSEGV.
            // The pipe is drained after every chunk, so a 4K write always fits.
            ssize_t w = write(wr, reinterpret_cast<void*>(addr + off), chunk);
            if (w != static_cast<ssize_t>(chunk)) {
                // F1-fixup: EFAULT (w <= 0) leaves the pipe clean — just
                // skip this library, keep scanning the rest of maps.
                // Only a partial write (w > 0) desyncs the pipe: drop it.
                if (w > 0) {
                    invalidate();
                }
                return false;
            }
            ssize_t r = ::read(rd, static_cast<char*>(buf) + off, chunk);
            if (r != static_cast<ssize_t>(chunk)) {
                invalidate();
                return false;
            }
            off += chunk;
        }
        return true;
    }
};

struct MemElf {
    uintptr_t base = 0;
    uintptr_t strtab = 0;
    uintptr_t symtab = 0;
    size_t strsz = 0;
    uint32_t nbucket = 0;
    uintptr_t bucket = 0;   // file-offset-independent: runtime address
    uintptr_t chain = 0;
    uint32_t ngnbucket = 0, symoffset = 0;
    uintptr_t gnbucket = 0;
    uintptr_t gnchain = 0;
    bool gnuHash = false;
    bool sysvHash = false;
};

static uint32_t ElfHash(const char* name) {
    uint32_t h = 0, g;
    while (*name) {
        h = (h << 4) + (uint8_t)*name++;
        g = h & 0xf0000000;
        h ^= g;
        h ^= g >> 24;
    }
    return h;
}

static uint32_t GnuHash(const char* name) {
    uint32_t h = 5381;
    while (*name) h += (h << 5) + (uint8_t)*name++;
    return h;
}

// Relocate a DT_* address tag to a runtime address. Link-time RVAs are
// small; already-relocated values are not. Compare against the load bias
// (PR1: the old 0x100000 magic threshold broke on large .so files such as
// libart.so > 1MB whose RVAs exceed it).
static uintptr_t RelocateAddr(uintptr_t v, uintptr_t bias) {
    if (v != 0 && v < bias) {
        v += bias;
    }
    return v;
}

bool MemElfOpen(ProbeIO& io, uintptr_t base, MemElf& out) {
    Elf64_Ehdr eh;
    if (!io.read(base, &eh, sizeof(eh))) return false;
    if (eh.e_ident[0] != 0x7f || eh.e_ident[1] != 'E' || eh.e_ident[2] != 'L' ||
        eh.e_ident[3] != 'F' || eh.e_ident[4] != ELFCLASS64) {
        return false;
    }
    // Dynamic program-header buffer with a sane upper bound (PR1: the old
    // `e_phnum > 32` cap rejected real-world large mappings).
    if (eh.e_phnum == 0 || eh.e_phnum > 256) return false;
    std::vector<Elf64_Phdr> ph(eh.e_phnum);
    if (!io.read(base + eh.e_phoff, ph.data(), eh.e_phnum * sizeof(ph[0])))
        return false;
    uintptr_t dynVaddr = 0;
    uintptr_t minLoadVaddr = UINTPTR_MAX;
    for (const auto& p : ph) {
        if (p.p_type == PT_LOAD && p.p_vaddr < minLoadVaddr) {
            minLoadVaddr = p.p_vaddr;
        }
        if (p.p_type == PT_DYNAMIC) {
            dynVaddr = p.p_vaddr;
        }
    }
    if (!dynVaddr || minLoadVaddr == UINTPTR_MAX) return false;
    // F4: `base` is the lowest readable mapping start of this file; if the
    // lowest PT_LOAD vaddr lies above it, the base assumption is wrong —
    // bail instead of underflowing the bias.
    if (minLoadVaddr > base) return false;
    // `base` is the lowest readable mapping start of this file; the load
    // bias is that start minus the lowest PT_LOAD vaddr.
    uintptr_t bias = base - minLoadVaddr;
    uintptr_t dynAddr = bias + dynVaddr;
    MemElf e;
    e.base = bias;  // all d_ptr RVAs below resolve against the bias
    // Dynamic tag walk with an upper bound against corrupt tables
    // (PR1: the old `i < 40` cap truncated long-but-valid DYNAMIC arrays).
    for (int i = 0; i < 512; i++) {
        Elf64_Dyn d;
        if (!io.read(dynAddr + i * sizeof(d), &d, sizeof(d))) return false;
        if (d.d_tag == DT_NULL) break;
        switch (d.d_tag) {
            case DT_STRTAB: e.strtab = RelocateAddr(d.d_un.d_ptr, bias); break;
            case DT_SYMTAB: e.symtab = RelocateAddr(d.d_un.d_ptr, bias); break;
            case DT_STRSZ: e.strsz = d.d_un.d_val; break;
            case DT_HASH: {
                uintptr_t haddr = RelocateAddr(d.d_un.d_ptr, bias);
                uint32_t h[2];
                if (!io.read(haddr, h, sizeof(h))) break;
                e.nbucket = h[0];
                if (e.nbucket == 0 || e.nbucket > 100000) break;
                e.bucket = haddr + 8;
                e.chain = e.bucket + (uintptr_t)e.nbucket * 4;
                e.sysvHash = true;
                break;
            }
            case DT_GNU_HASH: {
                uintptr_t haddr = RelocateAddr(d.d_un.d_ptr, bias);
                uint32_t h[4];
                if (!io.read(haddr, h, sizeof(h))) break;
                e.ngnbucket = h[0];
                e.symoffset = h[1];
                uint32_t bloomSize = h[2];
                if (e.ngnbucket == 0 || e.ngnbucket > 100000 ||
                    bloomSize > 1024) {
                    break;
                }
                uintptr_t bloom = haddr + 16;
                e.gnbucket = bloom + (uintptr_t)bloomSize * sizeof(uintptr_t);
                e.gnchain = e.gnbucket + (uintptr_t)e.ngnbucket * 4;
                e.gnuHash = true;
                break;
            }
        }
    }
    if (!e.strtab || !e.symtab || e.strsz == 0 || e.strsz > (1u << 24))
        return false;
    if (!e.gnuHash && !e.sysvHash) return false;
    out = e;
    return true;
}

bool MemElfReadSym(ProbeIO& io, const MemElf& e, uint32_t idx, Elf64_Sym& out) {
    return io.read(e.symtab + (uintptr_t)idx * sizeof(out), &out, sizeof(out));
}

bool MemElfStreq(ProbeIO& io, const MemElf& e, uint32_t st_name, const char* name) {
    if (st_name >= e.strsz) return false;
    // Read a bounded chunk; the NUL must be inside the string table.
    char buf[256];
    size_t want = e.strsz - st_name;
    if (want > sizeof(buf)) want = sizeof(buf);
    if (!io.read(e.strtab + st_name, buf, want)) return false;
    size_t i = 0;
    while (i < want && name[i] && buf[i] && name[i] == buf[i]) i++;
    if (i < want && name[i] == buf[i]) return true;  // both NUL
    // Name longer than the chunk: compare the tail directly.
    while (name[i]) {
        char c;
        if (!io.read(e.strtab + st_name + i, &c, 1) || c != name[i])
            return false;
        i++;
        if (i > 1024) return false;
    }
    char c;
    return io.read(e.strtab + st_name + i, &c, 1) && c == '\0';
}

void* MemElfLookup(ProbeIO& io, const MemElf& e, const char* name) {
    if (e.gnuHash) {
        uint32_t h = GnuHash(name);
        uint32_t n = 0;
        if (!io.read(e.gnbucket + (uintptr_t)(h % e.ngnbucket) * 4, &n, 4) ||
            n == 0) {
            return nullptr;
        }
        for (int guard = 0; guard < 100000; guard++) {
            uint32_t c = 0, idx = n - e.symoffset;
            if (!io.read(e.gnchain + (uintptr_t)idx * 4, &c, 4)) return nullptr;
            Elf64_Sym s;
            if (MemElfReadSym(io, e, n, s) && ((c ^ h) >> 1) == 0 &&
                s.st_shndx != SHN_UNDEF && MemElfStreq(io, e, s.st_name, name)) {
                return reinterpret_cast<void*>(e.base + s.st_value);
            }
            n++;
            if (c & 1) break;
        }
        return nullptr;
    }
    if (e.sysvHash) {
        uint32_t n = 0;
        if (!io.read(e.bucket + (uintptr_t)(ElfHash(name) % e.nbucket) * 4, &n,
                      4)) {
            return nullptr;
        }
        for (int guard = 0; n != 0 && guard < 100000; guard++) {
            Elf64_Sym s;
            if (!MemElfReadSym(io, e, n, s)) return nullptr;
            if (s.st_shndx != SHN_UNDEF && MemElfStreq(io, e, s.st_name, name)) {
                return reinterpret_cast<void*>(e.base + s.st_value);
            }
            if (!io.read(e.chain + (uintptr_t)n * 4, &n, 4)) return nullptr;
        }
    }
    return nullptr;
}

// Narrow name match for a foreign Xposed/LSPlant host library. F1: only
// tight engine markers — generic "zygisk" (PIF/Shamiko users) and "vector"
// (any app/library with "vector" in its name, e.g. VectorDrawable hosts)
// MUST NOT escalate. Called only for mappings that parsed as 64-bit ELF
// (see tryBind) or for loader-known objects below — never for raw
// .apk/.odex/.vdex/.art bytes.
bool LooksLikeForeignLibName(const std::string& p) {
    std::string lower;
    lower.reserve(p.size());
    for (char c : p) {
        lower.push_back(c >= 'A' && c <= 'Z' ? (char)(c + ('a' - 'A')) : c);
    }
    if (lower.find("lsposed") != std::string::npos ||
        lower.find("lspd") != std::string::npos ||
        lower.find("lsplant") != std::string::npos) {
        return true;
    }
    // Vector ships its engine inside a zygisk module lib (e.g.
    // .../zygisk_vector/.../libzygisk.so, statically linked — no LSPlant
    // symbols to bind). "zygisk" alone is NOT enough (Shamiko/PIF), it
    // must ride with an Xposed marker in the same path.
    if (lower.find("zygisk") != std::string::npos &&
        (lower.find("xposed") != std::string::npos ||
         lower.find("vector") != std::string::npos)) {
        return true;
    }
    return false;
}

// Scans /proc/self/maps (sees manually-mmapped libs too) and tries to bind
// the engine entry points from each candidate mapping. Only /data/* and
// memfd mappings are candidates (platform /system+/apex can never host a
// foreign engine); the header page must be readable.
bool ProbeForeignEngineMaps(EngineApi& out, bool& unusableOut) {
    FILE* f = fopen("/proc/self/maps", "r");
    if (!f) {
        __android_log_print(ANDROID_LOG_INFO, "LsplantBridge",
                            "probe maps: cannot open /proc/self/maps");
        return false;
    }
    // F4: RAII reader — pipe FDs and range cache die with this probe.
    ProbeIO io;
    if (!io.ensure()) {
        __android_log_print(ANDROID_LOG_INFO, "LsplantBridge",
                            "probe maps: no readable ranges");
        fclose(f);
        return false;
    }
    bool found = false;
    unusableOut = false;
    char line[1024];
    std::string lastPath;
    uintptr_t lastBase = 0;
    int linesScanned = 0, dataSeen = 0;
    auto tryBind = [&](const std::string& p, uintptr_t base) {
        if (IsOwnLib(p)) return;
        // Candidate origins only: zygisk/modules live under /data,
        // file-less engines under memfd.
        bool candidate = (p.compare(0, 6, "/data/") == 0) ||
                         (p.compare(0, 7, "/memfd:") == 0);
        if (!candidate) return;
        if (base == 0) return;
        dataSeen++;
        // F1: the name heuristic runs ONLY inside a successful ELF parse —
        // a failed MemElfOpen means .apk/.odex/.vdex/.art bytes, never an
        // engine, and must not escalate (no false DETECTED_UNUSABLE for
        // plain Zygisk PIF/Shamiko users or "vector"-named app libs).
        MemElf elf;
        if (!MemElfOpen(io, base, elf)) return;
        EngineApi api;
        api.handle = reinterpret_cast<void*>(base);
        api.origin = p + " (mem)";
        api.foreign = true;
        api.Init = reinterpret_cast<decltype(api.Init)>(
            MemElfLookup(io, elf, kSymInit));
        api.Hook = reinterpret_cast<decltype(api.Hook)>(
            MemElfLookup(io, elf, kSymHook));
        api.UnHook = reinterpret_cast<decltype(api.UnHook)>(
            MemElfLookup(io, elf, kSymUnHook));
        api.Deoptimize = reinterpret_cast<decltype(api.Deoptimize)>(
            MemElfLookup(io, elf, kSymDeoptimize));
        api.DobbyHook = reinterpret_cast<decltype(api.DobbyHook)>(
            MemElfLookup(io, elf, kSymDobbyHook));
        api.DobbyDestroy =
            reinterpret_cast<decltype(api.DobbyDestroy)>(
                MemElfLookup(io, elf, kSymDobbyDestroy));
        // 3-symbol foreign bind (PR1): Init/Dobby* optional.
        if (api.validForeign()) {
            __android_log_print(ANDROID_LOG_INFO, "LsplantBridge",
                                "bound foreign LSPlant engine: %s",
                                p.c_str());
            out = api;
            found = true;
            return;
        }
        // Escalate only on positive engine evidence: at least one LSPlant
        // entry point resolved but the 3-symbol set incomplete (hidden /
        // stripped build), or a tight engine name on a valid ELF.
        // Unknown mappings (Zygisk helpers, "vector"-named libs) are skipped.
        bool anySym = api.Init || api.Hook || api.UnHook || api.Deoptimize;
        if (anySym || LooksLikeForeignLibName(p)) {
            __android_log_print(ANDROID_LOG_WARN, "LsplantBridge",
                                "foreign Xposed/LSPlant traces in %s but entry "
                                "points unresolvable — standing down",
                                p.c_str());
            unusableOut = true;
        }
    };
    while (fgets(line, sizeof(line), f)) {
        linesScanned++;
        uintptr_t start = 0;
        char perms[5] = "";
        char path[768] = "";
        if (sscanf(line, "%lx-%*x %4s %*x %*s %*d %767[^\n]", &start, perms,
                   path) < 2) {
            continue;
        }
        std::string p = path;
        while (!p.empty() && (p[0] == ' ' || p[0] == '\t')) p.erase(0, 1);
        if (p.empty() || p[0] == '[') {
            if (!lastPath.empty()) tryBind(lastPath, lastBase);
            lastPath.clear();
            if (found) break;
            continue;
        }
        if (p != lastPath) {
            if (!lastPath.empty()) tryBind(lastPath, lastBase);
            if (found) break;
            lastPath = p;
            // Base = lowest mapping of the file (header lives there even
            // when the first line is an executable segment).
            lastBase = (perms[0] == 'r') ? start : 0;
            continue;
        }
        // Same file: keep the minimum readable start as the base.
        if (perms[0] == 'r' && (lastBase == 0 || start < lastBase)) {
            lastBase = start;
        }
    }
    if (!found && !lastPath.empty()) tryBind(lastPath, lastBase);
    __android_log_print(ANDROID_LOG_INFO, "LsplantBridge",
                        "probe maps: scanned=%d dataCandidates=%d",
                        linesScanned, dataSeen);
    fclose(f);
    return found;
}

// Finds an already-loaded LSPlant engine that is NOT ours. Returns true and
// fills `out` (handle kept open — do not dlclose). When foreign traces are
// recognizable but unbindable, records DETECTED_UNUSABLE instead: callers
// must NOT load our own engine on top (double-hooked ART). Call with
// g_engineMutex held.
bool ProbeForeignEngine(EngineApi& out) {
    // Path 1: /proc/self/maps + in-memory ELF parse. Sees manually-mmapped
    // engines (zygisk) that the dynamic loader doesn't know about.
    bool unusable = false;
    if (ProbeForeignEngineMaps(out, unusable)) {
        g_foreignState = ForeignState::BOUND;
        return true;
    }
    // Path 2: loader-known objects via dlopen(NOLOAD) + dlsym. Only
    // /data/* and memfd mappings can host a foreign engine — dlopen takes
    // the loader lock, so never touch platform libraries here.
    std::vector<std::string> paths;
    dl_iterate_phdr(CollectCb, &paths);
    for (const auto& path : paths) {
        if (IsOwnLib(path)) continue;
        bool candidate = (path.compare(0, 6, "/data/") == 0) ||
                         (path.compare(0, 7, "/memfd:") == 0);
        if (!candidate) continue;
        void* h = dlopen(path.c_str(), RTLD_LAZY | RTLD_NOLOAD);
        if (!h) continue;
        if (BindHandle(h, path.c_str(), true, out)) {
            __android_log_print(ANDROID_LOG_INFO, "LsplantBridge",
                                "bound foreign LSPlant engine: %s", path.c_str());
            g_foreignState = ForeignState::BOUND;
            return true;
        }
        // F1: same positive-evidence rule as the maps path — at least one
        // LSPlant entry point present but the 3-symbol set incomplete, or
        // a tight engine name on a loader-known object. Plain Zygisk
        // helpers and "vector"-named libs never escalate.
        bool anySym = dlsym(h, kSymInit) || dlsym(h, kSymHook) ||
                      dlsym(h, kSymUnHook) || dlsym(h, kSymDeoptimize);
        if (anySym || LooksLikeForeignLibName(path)) {
            unusable = true;
            __android_log_print(ANDROID_LOG_WARN, "LsplantBridge",
                                "foreign Xposed/LSPlant traces in %s but entry "
                                "points unresolvable — standing down",
                                path.c_str());
        }
        dlclose(h);
    }
    if (unusable) {
        g_foreignState = ForeignState::DETECTED_UNUSABLE;
    }
    return false;
}

bool LoadOwnEngine(EngineApi& out) {
    // Same resolution Java's loadLibrary would do (/system/lib64).
    void* hPlant = dlopen("liblsplant.so", RTLD_LAZY);
    void* hDobby = dlopen("libdobby.so", RTLD_LAZY);
    if (!hPlant || !hDobby) {
        __android_log_print(ANDROID_LOG_ERROR, "LsplantBridge",
                            "own engine load failed: lsplant=%p dobby=%p", hPlant,
                            hDobby);
        return false;
    }
    // LSPlant entry points live in liblsplant, Dobby's in libdobby.
    EngineApi api;
    api.handle = hPlant;
    api.origin = "liblsplant.so";
    api.foreign = false;
    api.Init = reinterpret_cast<decltype(api.Init)>(dlsym(hPlant, kSymInit));
    api.Hook = reinterpret_cast<decltype(api.Hook)>(dlsym(hPlant, kSymHook));
    api.UnHook =
        reinterpret_cast<decltype(api.UnHook)>(dlsym(hPlant, kSymUnHook));
    api.Deoptimize = reinterpret_cast<decltype(api.Deoptimize)>(
        dlsym(hPlant, kSymDeoptimize));
    api.DobbyHook = reinterpret_cast<decltype(api.DobbyHook)>(
        dlsym(hDobby, kSymDobbyHook));
    api.DobbyDestroy = reinterpret_cast<decltype(api.DobbyDestroy)>(
        dlsym(hDobby, kSymDobbyDestroy));
    if (!api.validOwn()) {
        __android_log_print(ANDROID_LOG_ERROR, "LsplantBridge",
                            "own engine symbols incomplete");
        return false;
    }
    __android_log_print(ANDROID_LOG_INFO, "LsplantBridge", "bound own engine");
    out = api;
    return true;
}

constexpr const char* kLibArt = "libart.so";

void* InlineHooker(void* target, void* hooker) {
    void* origin = nullptr;
    if (g_engine.DobbyHook && g_engine.DobbyHook(target, hooker, &origin) == 0) {
        return origin;
    }
    return nullptr;
}

bool InlineUnhooker(void* func) {
    return g_engine.DobbyDestroy && g_engine.DobbyDestroy(func) == 0;
}

// ART 17 removed ClassLinker::FixupStaticTrampolines* (all 3 overloads).
// LSPlant 6.4 requires hooking them at Init and aborts without them, yet
// NOTHING on ART 17 calls them either. Stand in with a hookable no-op so
// Init proceeds: Dobby patches the stub (never executed), RegisterNative
// and the rest of Init run normally.
//
// PR1: the old 4-byte `ret` stub sat with zero gap before the next symbol,
// so ANY ARM64 inline-hook (>= 12-16 B) overwrote the neighbour. This is a
// 64-byte-aligned 68-byte NOP sled + ret: any hook overwrites only sled.
#if defined(__aarch64__)
__attribute__((naked, noinline, used, aligned(64)))
extern "C" void lsp_fixup_stub(void) {
    __asm__ volatile(
        "nop\n nop\n nop\n nop\n"
        "nop\n nop\n nop\n nop\n"
        "nop\n nop\n nop\n nop\n"
        "nop\n nop\n nop\n nop\n"
        "ret\n");
}
#else
__attribute__((noinline, used, aligned(64)))
extern "C" void lsp_fixup_stub(void) {
    for (volatile int i = 0; i < 16; ++i) {
    }
}
#endif

void* ArtResolver(std::string_view symbol) {
    // NOTE: no per-request logging here — Init fires ~25 queries and logd
    // overhead was measurable. Only the stub stand-in logs (once per boot).
    std::string name(symbol);
    if (name == "_ZN3art11ClassLinker22FixupStaticTrampolinesEPNS_6ThreadENS_6ObjPtrINS_6mirror5ClassEEE" ||
        name == "_ZN3art11ClassLinker22FixupStaticTrampolinesENS_6ObjPtrINS_6mirror5ClassEEE" ||
        name == "_ZN3art11ClassLinker22FixupStaticTrampolinesEPNS_6mirror5ClassE") {
        __android_log_print(ANDROID_LOG_DEBUG, "LsplantBridge",
                            "ArtResolver: stub stand-in for removed %s", name.c_str());
        return reinterpret_cast<void*>(lsp_fixup_stub);
    }
    void* addr = artelf::ResolveExact(kLibArt, name.c_str());
    if (addr != nullptr) {
        return addr;
    }
    return artelf::ResolvePrefix(kLibArt, symbol);
}

void* ArtPrefixResolver(std::string_view prefix) {
    return artelf::ResolvePrefix(kLibArt, prefix);
}

bool g_init_ok = false;

bool EnsureInit(JNIEnv* env) {
    std::lock_guard<std::mutex> lock(g_engineMutex);
    if (g_init_ok) {
        return true;
    }
    // A previous probe already proved the foreign engine unusable AND
    // unbindable: loading our own engine on top would double-hook ART.
    if (g_foreignState == ForeignState::DETECTED_UNUSABLE) {
        __android_log_print(ANDROID_LOG_WARN, "LsplantBridge",
                            "foreign engine detected but unusable — "
                            "own engine load refused (stand-down)");
        return false;
    }
    // Foreign engine first: if Vector/LSPosed already injected its LSPlant
    // core into this process, bind to it and never load our own prebuilts —
    // two cores in one process is the native conflict.
    // NOTE: a 3-symbol foreign bind (no Init/Dobby*) is sufficient here.
    // F2: when the probe reports DETECTED_UNUSABLE, our own engine must NOT
    // be loaded on top (the old short-circuit still called LoadOwnEngine
    // via `&&` before reaching the state check below).
    if (!g_engine.validForeign()) {
        if (!ProbeForeignEngine(g_engine)) {
            if (g_foreignState == ForeignState::DETECTED_UNUSABLE) {
                __android_log_print(ANDROID_LOG_WARN, "LsplantBridge",
                                    "foreign engine detected but unusable — "
                                    "own engine load refused (stand-down)");
                return false;
            }
            if (!LoadOwnEngine(g_engine)) {
                __android_log_print(ANDROID_LOG_ERROR, "LsplantBridge",
                                    "no usable LSPlant engine (foreign or own)");
                return false;
            }
        }
    }
    // The probe may have just escalated to DETECTED_UNUSABLE.
    if (g_foreignState == ForeignState::DETECTED_UNUSABLE) {
        __android_log_print(ANDROID_LOG_WARN, "LsplantBridge",
                            "foreign engine detected but unusable — "
                            "own engine load refused (stand-down)");
        return false;
    }
    // A bound foreign engine (Vector/LSPosed) already initialized its own
    // LSPlant when it injected this process — calling Init again would
    // re-hook ART symbols on top of it (double-hooked trampolines) or fail.
    // Hook/Deoptimize entry points are usable as bound.
    if (g_engine.foreign) {
        g_init_ok = true;
        __android_log_print(ANDROID_LOG_INFO, "LsplantBridge",
                            "reusing already-initialized foreign engine (%s)",
                            g_engine.origin.c_str());
        return true;
    }
    lsplant::InitInfo info{
        .inline_hooker = InlineHooker,
        .inline_unhooker = InlineUnhooker,
        .art_symbol_resolver = ArtResolver,
        .art_symbol_prefix_resolver = ArtPrefixResolver,
    };
    g_init_ok = false;
    struct timespec t0, t1;
    clock_gettime(CLOCK_MONOTONIC, &t0);
    g_init_ok = g_engine.Init(env, info);
    clock_gettime(CLOCK_MONOTONIC, &t1);
    long ms = (t1.tv_sec - t0.tv_sec) * 1000 +
              (t1.tv_nsec - t0.tv_nsec) / 1000000;
    __android_log_print(ANDROID_LOG_INFO, "LsplantBridge",
                        "engine Init %s in %ldms (bound to %s, foreign=%d)",
                        g_init_ok ? "ok" : "FAILED", ms,
                        g_engine.origin.c_str(), g_engine.foreign);
    artelf::LogCacheStats();
    if (!g_init_ok) {
        __android_log_print(ANDROID_LOG_ERROR, "LsplantBridge",
                            "engine Init failed (bound to %s, foreign=%d)",
                            g_engine.origin.c_str(), g_engine.foreign);
    }
    return g_init_ok;
}

bool ForeignEnginePresent() {
    std::lock_guard<std::mutex> lock(g_engineMutex);
    if (g_foreignState == ForeignState::DETECTED_UNUSABLE) return false;
    if (g_engine.validForeign()) return g_engine.foreign;
    struct timespec t0, t1;
    clock_gettime(CLOCK_MONOTONIC, &t0);
    EngineApi api;
    bool hit = ProbeForeignEngine(api);
    clock_gettime(CLOCK_MONOTONIC, &t1);
    long ms = (t1.tv_sec - t0.tv_sec) * 1000 + (t1.tv_nsec - t0.tv_nsec) / 1000000;
    __android_log_print(ANDROID_LOG_INFO, "LsplantBridge",
                        "probe done: foreign=%d in %ldms", hit, ms);
    if (hit) {
        // Keep the bound handle — EnsureInit will reuse it.
        g_engine = api;
        return true;
    }
    return false;
}

int ForeignEngineState() {
    std::lock_guard<std::mutex> lock(g_engineMutex);
    if (g_foreignState == ForeignState::DETECTED_UNUSABLE) {
        return static_cast<int>(ForeignState::DETECTED_UNUSABLE);
    }
    if (g_engine.validForeign() && g_engine.foreign) {
        return static_cast<int>(ForeignState::BOUND);
    }
    EngineApi api;
    if (ProbeForeignEngine(api)) {
        g_engine = api;
        return static_cast<int>(ForeignState::BOUND);
    }
    if (g_foreignState == ForeignState::DETECTED_UNUSABLE) {
        return static_cast<int>(ForeignState::DETECTED_UNUSABLE);
    }
    return static_cast<int>(ForeignState::NONE);
}

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_org_pixel_customparts_manager_lsplant_LsplantBridge_nativeInit(JNIEnv* env, jclass) {
    return EnsureInit(env) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jobject JNICALL
Java_org_pixel_customparts_manager_lsplant_LsplantBridge_nativeDoHook(JNIEnv* env, jclass,
                                                                      jobject target, jobject hooker,
                                                                      jobject callback) {
    if (!EnsureInit(env)) {
        return nullptr;
    }
    return g_engine.Hook(env, target, hooker, callback);
}

JNIEXPORT void JNICALL
Java_org_pixel_customparts_manager_lsplant_LsplantBridge_nativeDeoptimize(JNIEnv* env, jclass,
                                                                         jobject method) {
    if (!EnsureInit(env)) {
        return;
    }
    g_engine.Deoptimize(env, method);
}

JNIEXPORT jboolean JNICALL
Java_org_pixel_customparts_manager_lsplant_LsplantBridge_nativeForeignEnginePresent(
    JNIEnv*, jclass) {
    return ForeignEnginePresent() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_org_pixel_customparts_manager_lsplant_LsplantBridge_nativeForeignState(
    JNIEnv*, jclass) {
    return ForeignEngineState();
}

}  // extern "C"
