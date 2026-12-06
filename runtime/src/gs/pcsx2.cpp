// PCSX2's GS as the renderer, for the Android build (PS2_PCSX2GS). The adapter between the runtime's GS seam (gs.cpp, gif.cpp)
// and the port's bridge (android/app/src/main/cpp/pcsx2gs/glue/gs_bridge.h). Without PS2_PCSX2GS every call here does
// nothing, so the other builds do not change.
//
// Three things the runtime does not do for PCSX2 and this file does:
//  - Privileged registers: the EE's writes are kept in a shadow (note_privileged). A vblank copies the shadow and the CSR,
//    IMR, BUSDIR and SIGLBLID values into a snapshot (note_vblank) on the emulation thread; vsync() presents the oldest
//    snapshot on the drawing thread. So the registers at a vsync are the ones of that vblank, even when the drawing thread
//    runs behind.
//  - GIF before the window: PCSX2's GS can only be opened with a window. GIF that comes before attach() is kept (up to
//    16 MiB) and sent in order when the GS opens.
//  - One mutex: the bridge serializes its calls; this file's mutex keeps the snapshot queue and the early GIF in order.
#include "gs.hpp"

#ifdef PS2_PCSX2GS
#include "pcsx2gs/glue/gs_bridge.h"
#endif

#include <atomic>
#include <cstdio>
#include <cstring>
#include <deque>
#include <mutex>
#include <vector>

namespace ps2::gs::pcsx2 {
namespace {

// WindowTarget::Kind::Android (runtime/include/ps2/system.hpp)
constexpr int kKindAndroid = 5;
constexpr std::size_t kEarlyCapBytes = 16u << 20;

std::atomic<bool> g_on{false};
// Two locks: the emulation thread's register writes must not wait for GIF or a present. g_state_mutex: g_regs and
// g_snapshots. g_gs_mutex: the GS (opened, surface, early GIF) and every call into the bridge.
std::mutex g_state_mutex;
std::mutex g_gs_mutex;
float g_scale = 1.0f;
bool g_vsync = false;
bool g_opengl = false;           // the app's choice: the OpenGL ES renderer instead of Vulkan
bool g_opened = false;          // the GS is open (after the first attach with a surface)
void *g_surface = nullptr;      // the ANativeWindow the GS draws into; null while the app has no surface
std::uint64_t g_regs[15] = {};  // the EE's writes to the privileged registers, PS2 map order (0x12000000 + 0x10 * i)

struct Snapshot {
    std::uint64_t regs[15];
    std::uint64_t csr, imr, busdir, siglblid;
};
std::deque<Snapshot> g_snapshots;  // one per vblank, taken by vsync()

struct EarlyChunk {
    int path;
    std::vector<std::uint8_t> bytes;
    std::uint32_t qwc;
};
std::vector<EarlyChunk> g_early;
std::size_t g_early_bytes = 0;
bool g_early_overflow = false;

#ifdef PS2_PCSX2GS
void send_gif(int path, const std::uint8_t *data, std::uint32_t qwc)
{
    pcsx2gs_bridge::gif(static_cast<std::uint32_t>(path), data, qwc);
}
#endif

} // namespace

bool enabled() { return g_on.load(std::memory_order_acquire); }

void configure(bool on, float scale, bool vsync, bool opengl)
{
#ifdef PS2_PCSX2GS
    std::lock_guard<std::mutex> lock(g_gs_mutex);
    g_scale = scale > 0.0f ? scale : 1.0f;
    g_vsync = vsync;
    g_opengl = opengl;
    g_on.store(on, std::memory_order_release);
#else
    if (on) std::fprintf(stderr, "[gs] PS2_GS_BACKEND=pcsx2 needs the Android build with PS2_PCSX2GS: using the runtime's own renderer\n");
    (void)scale;
    (void)vsync;
    (void)opengl;
    g_on.store(false, std::memory_order_release);
#endif
}

void gif(int path, const std::uint8_t *data, std::uint32_t qwc)
{
    if (!enabled() || !data || qwc == 0 || path < 1 || path > 3) return;
#ifdef PS2_PCSX2GS
    std::lock_guard<std::mutex> lock(g_gs_mutex);
    if (!g_opened) {
        const std::size_t bytes = static_cast<std::size_t>(qwc) * 16u;
        if (g_early_bytes + bytes > kEarlyCapBytes) {
            if (!g_early_overflow) std::fprintf(stderr, "[gs] pcsx2: GIF before the window is over %zu MiB; the rest is dropped\n", kEarlyCapBytes >> 20);
            g_early_overflow = true;
            return;
        }
        g_early.push_back(EarlyChunk{path, std::vector<std::uint8_t>(data, data + bytes), qwc});
        g_early_bytes += bytes;
        return;
    }
    send_gif(path, data, qwc);
#else
    (void)path;
    (void)data;
    (void)qwc;
#endif
}

void read(std::uint8_t *data, std::uint32_t qwords)
{
    if (!enabled() || !data || qwords == 0) return;
    std::memset(data, 0, static_cast<std::size_t>(qwords) * 16u);
#ifdef PS2_PCSX2GS
    std::lock_guard<std::mutex> lock(g_gs_mutex);
    if (g_opened) pcsx2gs_bridge::read_fifo(data, qwords);
#endif
}

void note_privileged(std::uint32_t address, std::uint64_t value)
{
    if (!enabled()) return;
    // the registers of the 0x12000000 block: PMODE (0x00) to BGCOLOR (0xE0), 16 bytes apart
    const std::uint32_t offset = address & 0x1FFFu;
    if (offset >= 0x100u || (offset & 0xFu) != 0) return;
    std::lock_guard<std::mutex> lock(g_state_mutex);
    g_regs[offset >> 4] = value;
}

void note_vblank(std::uint64_t csr, std::uint64_t imr, std::uint64_t busdir, std::uint64_t siglblid)
{
    if (!enabled()) return;
    std::lock_guard<std::mutex> lock(g_state_mutex);
    Snapshot s;
    for (int i = 0; i < 15; ++i) s.regs[i] = g_regs[i];
    s.csr = csr;
    s.imr = imr;
    s.busdir = busdir;
    s.siglblid = siglblid;
    g_snapshots.push_back(s);
}

void vsync()
{
    if (!enabled()) return;
#ifdef PS2_PCSX2GS
    Snapshot s;
    {
        std::lock_guard<std::mutex> state(g_state_mutex);
        if (g_snapshots.empty()) return;
        s = g_snapshots.front();
        g_snapshots.pop_front();
    }
    std::lock_guard<std::mutex> lock(g_gs_mutex);
    if (!g_opened || !g_surface) return;  // no window (the app is in the background): the field is not shown

    pcsx2gs_bridge::PrivRegs regs;
    for (int i = 0; i < 15; ++i) regs.regset1[i] = s.regs[i];
    regs.csr = s.csr;
    regs.imr = s.imr;
    regs.busdir = s.busdir;
    regs.siglblid = s.siglblid;
    pcsx2gs_bridge::vsync(regs);
#endif
}

bool attach(int kind, void *surface, std::uint32_t width, std::uint32_t height)
{
    if (!enabled()) return false;
#ifdef PS2_PCSX2GS
    if (kind != kKindAndroid || !surface || width == 0 || height == 0) return false;
    std::lock_guard<std::mutex> lock(g_gs_mutex);
    // The window first: PCSX2 reads it when the GS opens, and resizes the swap chain when it is open already.
    pcsx2gs_bridge::update_window(surface, width, height);
    if (!g_opened) {
        pcsx2gs_bridge::OpenParams params;
        params.scale = g_scale;
        params.vsync = g_vsync;
        params.opengl = g_opengl;
        if (!pcsx2gs_bridge::open(params)) {
            std::fprintf(stderr, "[gs] pcsx2: the GS could not be opened on this surface (neither Vulkan nor OpenGL ES)\n");
            return false;
        }
        // The scale belongs in this line: a phone draws 4x the pixels of a desktop at 2x, and a wrong scale looks exactly
        // like a slow phone (it caused a fall from 9 fps to 5 until the setting read one step off).
        std::fprintf(stderr, "[gs] pcsx2: the GS draws with %s at %.2fx internal resolution\n", pcsx2gs_bridge::renderer_name(),
                     static_cast<double>(g_scale));
        // The app's Hardware Download Mode (PS2_PCSX2_DOWNLOAD, set by up_android.cpp): 0 exact .. 4 no read-backs.
        if (const char *mode = std::getenv("PS2_PCSX2_DOWNLOAD"))
            pcsx2gs_bridge::set_download_mode(std::atoi(mode));
        g_opened = true;
        for (const EarlyChunk &c : g_early) send_gif(c.path, c.bytes.data(), c.qwc);
        g_early.clear();
        g_early_bytes = 0;
    }
    g_surface = surface;
    return true;
#else
    (void)kind;
    (void)surface;
    (void)width;
    (void)height;
    return false;
#endif
}

void resize(std::uint32_t width, std::uint32_t height)
{
#ifdef PS2_PCSX2GS
    if (!enabled() || width == 0 || height == 0) return;
    std::lock_guard<std::mutex> lock(g_gs_mutex);
    if (g_opened && g_surface) pcsx2gs_bridge::update_window(g_surface, width, height);
#else
    (void)width;
    (void)height;
#endif
}

void detach()
{
    if (!enabled()) return;
    std::lock_guard<std::mutex> lock(g_gs_mutex);
    // The GS stays open (its VRAM is kept); nothing is presented until the next attach.
    g_surface = nullptr;
}

} // namespace ps2::gs::pcsx2
