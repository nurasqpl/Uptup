// Bridge from the port's interface (gs_bridge.h) to PCSX2's GS entry points (pcsx2/GS/GS.h). Written for this port.
//
// Every call takes one mutex, so the GS is entered from one thread at a time. The GS needs its privileged registers
// in g_RealGSMem (the block that GS.h calls PS2MEM_GS), at the offsets of GSPrivRegSet: register i of the 15 at
// 16 * i, then CSR at 0x1000, IMR at 0x1010, BUSDIR at 0x1040 and SIGLBLID at 0x1080.
#include "gs_bridge.h"

#include "Config.h"
#include "Memory.h"
#include "GS.h"
#include "common/Console.h"
#include "common/WindowInfo.h"

#if defined(__ANDROID__)
#include <android/log.h>
#endif
#include <cstdio>
#include <cstring>
#include <algorithm>
#include <filesystem>
#include <mutex>
#include <string>
#include <system_error>

// From host_glue.cpp: the render window that Host::AcquireRenderWindow returns, and putting it back after a failed
// open (GSopen releases the window when it fails).
void pcsx2gs_glue_set_window(const WindowInfo& window);
void pcsx2gs_glue_restore_window();

// The GS's privileged-register block (GS.h declares it; the bridge owns it, since it is what it hands to GSopen).
alignas(16) u8 g_RealGSMem[Ps2MemSize::GSregs] = {};

namespace pcsx2gs_bridge
{
namespace
{

std::mutex g_mutex;
bool g_open = false;
GSRendererType g_renderer = GSRendererType::Auto;  // what open() created, for renderer_name()

// The app's display settings, applied to the GS. The aspect ratio is written to both the GS option and the live
// presentation value (see set_aspect_ratio); the refresh rate feeds the FIFO throttle's rate cap.
int g_aspect_idx = 2;        // 0 = 16:9, 1 = 4:3, 2 = Stretch (full screen, the device's own aspect)
float g_refresh_rate = 0.0f; // display refresh rate in Hz, from the app's Display (0 = unknown)
// The current window, kept so set_refresh_rate() can rebuild the WindowInfo with the new refresh rate.
void* g_window_surface = nullptr;
uint32_t g_window_width = 0;
uint32_t g_window_height = 0;

// The highest internal resolution multiplier the GS may use. On this device even 2x is not safe: under a GPU-heavy
// scene the frame rate drops to ~33 fps and the Surface's BLASTBufferQueue saturates on every acquire
// ("Can not acquire next buffer (WTC=false), ret=2" - a known Adreno tiler-driver acquire/present stall), so frames
// drop out of view. 1x (the PS2's native resolution) renders at a steady ~55 fps with no ret=2, so it is the reliable
// ceiling the bridge enforces no matter what scale the app passes in.
constexpr float kMaxUpscaleMultiplier = 1.0f;

// Applies g_aspect_idx to the GS. Must be called with g_mutex held (or before the device exists).
void apply_aspect()
{
    AspectRatioType ar;
    switch (g_aspect_idx)
    {
        case 0: ar = AspectRatioType::R16_9; break;
        case 1: ar = AspectRatioType::R4_3; break;
        default: ar = AspectRatioType::Stretch; break;
    }
    GSConfig.AspectRatio = ar;
    // The pinned tree's CalculateDrawDstRect reads EmuConfig.CurrentAspectRatio and never copies GSConfig.AspectRatio
    // into it, so both are set: the GS option stays consistent and the on-screen frame actually changes.
    EmuConfig.CurrentAspectRatio = ar;
}

// GSPrivRegSet offsets (pcsx2/GS/GSRegs.h).
constexpr uint32_t kRegStride = 0x10;
constexpr uint32_t kCsrOffset = 0x1000;
constexpr uint32_t kImrOffset = 0x1010;
constexpr uint32_t kBusdirOffset = 0x1040;
constexpr uint32_t kSiglblidOffset = 0x1080;
constexpr uint32_t kCsrFieldBit = 13;

void put_reg(uint32_t offset, uint64_t value)
{
	std::memcpy(g_RealGSMem + offset, &value, sizeof(value));
}

#if defined(__ANDROID__)
// PCSX2 writes its messages (Console.Error, ERROR_LOG, Console.WriteLn) only to the callbacks of a log level: with none set,
// they are dropped, so the reason a GPU device could not be made never reached the log. They go to logcat as pcsx2-console.
void console_to_logcat(LOGLEVEL level, ConsoleColors, std::string_view message)
{
	const int priority = (level == LOGLEVEL_ERROR) ? ANDROID_LOG_ERROR : (level == LOGLEVEL_WARNING) ? ANDROID_LOG_WARN : ANDROID_LOG_INFO;
	__android_log_print(priority, "pcsx2-console", "%.*s", static_cast<int>(message.size()), message.data());
}
#endif

} // namespace

void set_folders(const char* resources, const char* cache)
{
	std::lock_guard<std::mutex> lock(g_mutex);
	EmuFolders::Resources = resources ? resources : "";
	EmuFolders::Cache = cache ? cache : "";
	// The GS writes its shader index and pipeline cache into Cache with plain open-for-write calls and only prints
	// "Failed to open index file ... for writing" when that fails (no folders are made for it). Create it here.
	if (!EmuFolders::Cache.empty())
	{
		std::error_code ec;
		std::filesystem::create_directories(EmuFolders::Cache, ec);
		if (ec)
		{
#if defined(__ANDROID__)
			__android_log_print(ANDROID_LOG_WARN, "pcsx2gs", "cannot make the GS cache folder %s: %s",
				EmuFolders::Cache.c_str(), ec.message().c_str());
#else
			std::fprintf(stderr, "pcsx2gs: cannot make the GS cache folder %s: %s\n", EmuFolders::Cache.c_str(),
				ec.message().c_str());
#endif
		}
	}
}

bool open(const OpenParams& params)
{
	std::lock_guard<std::mutex> lock(g_mutex);
	if (g_open)
		return true;

#if defined(__ANDROID__)
	Log::SetHostOutputLevel(LOGLEVEL_INFO, console_to_logcat);
#endif

	// The render window comes from the glue (pcsx2gs_glue_set_window), which GS reads when it opens.
	// The app asks for one renderer ("Vulkan" or "OpenGL ES"), and if its device cannot make it, the other one is tried:
	// a phone whose driver has no usable Vulkan gets the same game on GLES instead of "Failed to create GS device".
	// The order is the app's choice first, then the other renderer.
	const GSRendererType first = params.opengl ? GSRendererType::OGL : GSRendererType::VK;
	const GSRendererType second = params.opengl ? GSRendererType::VK : GSRendererType::OGL;
	for (const GSRendererType renderer : {first, second})
	{
		Pcsx2Config::GSOptions options;  // its constructor sets the tree's defaults (see host_glue.cpp)
		options.Renderer = renderer;
		options.UpscaleMultiplier = std::min(params.scale, kMaxUpscaleMultiplier);
		// Vulkan talks to the whole swap chain of the surface; the GL context is bound to the window it opened with.
		// Both read Host::AcquireRenderWindow, which returns the ANativeWindow the JNI layer stored.
		const GSVSyncMode vsync = params.vsync ? GSVSyncMode::FIFO : GSVSyncMode::Disabled;
		// allow_present_throttle must match vsync: when FIFO is on, the GS must skip presentations that
		// arrive faster than the display refresh (GSDevice::ShouldSkipPresentingFrame, gated on
		// m_allow_present_throttle). Without it the GS presents every field as fast as the emulation
		// produces it, overrunning SurfaceFlinger's buffer pool and flooding
		// "BLASTBufferQueue: Can not acquire next buffer (WTC=false), ret=2" — which surfaces as the
		// menu/texture flicker. FIFO alone paces the swapchain acquire but does not skip frames.
		const bool allow_present_throttle = params.vsync;
		if (GSopen(options, renderer, g_RealGSMem, vsync, allow_present_throttle))
		{
			g_renderer = renderer;
			g_open = true;
			// The aspect ratio is not part of OpenParams; apply the app's choice now so the first frame is framed
			// the way the app asked (Stretch = full screen by default, not the GS's 4:3/3:2 letterbox).
			apply_aspect();
			if (renderer != first)
			{
				// Not silent: a "Safe Compatibility" phone whose GLES cannot make a context runs on Vulkan, and the log
				// has to say so, or the setting looks ignored.
#if defined(__ANDROID__)
				__android_log_print(ANDROID_LOG_WARN, "pcsx2gs",
					"the %s renderer could not be created: the GS runs on %s instead (the GS's own lines above say why)",
					first == GSRendererType::OGL ? "OpenGL ES" : "Vulkan", renderer == GSRendererType::OGL ? "OpenGL ES" : "Vulkan");
#else
				std::fprintf(stderr, "pcsx2gs: the %s renderer could not be created: the GS runs on %s instead\n",
					first == GSRendererType::OGL ? "OpenGL ES" : "Vulkan", renderer == GSRendererType::OGL ? "OpenGL ES" : "Vulkan");
#endif
			}
			return true;
		}
		// A failed open leaves a device and a window behind (GSopen calls Host::ReleaseRenderWindow on failure, so the
		// window is taken again here): put the window back for the second try, and say clearly what was tried.
		pcsx2gs_glue_restore_window();
	}
	return false;
}

const char* renderer_name()
{
	std::lock_guard<std::mutex> lock(g_mutex);
	return g_renderer == GSRendererType::OGL ? "OpenGL ES" : g_renderer == GSRendererType::VK ? "Vulkan" : "";
}

void close()
{
	std::lock_guard<std::mutex> lock(g_mutex);
	if (!g_open)
		return;
	GSclose();
	g_open = false;
}

void gif(uint32_t path, const uint8_t* data, uint32_t qwc)
{
	std::lock_guard<std::mutex> lock(g_mutex);
	if (!g_open || !data || qwc == 0)
		return;
	switch (path)
	{
		case 1:
		{
			// GSgifTransfer1 reads a 16 KiB ring from the address addr to its end: copy the packet to the end of the
			// ring, in pieces of at most 16 KiB.
			static uint8_t ring[0x4000];
			while (qwc > 0)
			{
				const uint32_t n = qwc < 0x400u ? qwc : 0x400u;
				const uint32_t addr = 0x4000u - n * 16u;
				std::memcpy(ring + addr, data, static_cast<size_t>(n) * 16u);
				GSgifTransfer1(ring, addr);
				data += static_cast<size_t>(n) * 16u;
				qwc -= n;
			}
			break;
		}
		case 2:
			GSgifTransfer2(const_cast<uint8_t*>(data), qwc);
			break;
		case 3:
			GSgifTransfer(data, qwc);
			break;
		default:
			break;
	}
}

bool is_open()
{
	std::lock_guard<std::mutex> lock(g_mutex);
	return g_open;
}

void vsync(const PrivRegs& regs)
{
	std::lock_guard<std::mutex> lock(g_mutex);
	if (!g_open)
		return;

	for (uint32_t i = 0; i < 15; i++)
		put_reg(i * kRegStride, regs.regset1[i]);
	put_reg(kCsrOffset, regs.csr);
	put_reg(kImrOffset, regs.imr);
	put_reg(kBusdirOffset, regs.busdir);
	put_reg(kSiglblidOffset, regs.siglblid);

	// The field the GS shows: CSR.FIELD. The polarity is not checked yet against the EE's own vsync call (the
	// reference tree does not include it), so an interlaced game may show the wrong field until it is.
	const u32 field = static_cast<u32>((regs.csr >> kCsrFieldBit) & 1u);
	GSvsync(field, true);
}

void reset(bool hardware_reset)
{
	std::lock_guard<std::mutex> lock(g_mutex);
	if (g_open)
		GSreset(hardware_reset);
}

void read_fifo(uint8_t* dst, uint32_t qwc)
{
	std::lock_guard<std::mutex> lock(g_mutex);
	if (g_open && dst && qwc > 0)
		GSInitAndReadFIFO(dst, qwc);
}

uint32_t read_local(uint8_t* dst, uint32_t size, uint64_t bitbltbuf, uint64_t trxpos, uint64_t trxreg)
{
	std::lock_guard<std::mutex> lock(g_mutex);
	if (!g_open || !dst || size < 16)
		return 0;
	const uint32_t qwc = size / 16;
	GSReadLocalMemoryUnsync(dst, qwc, bitbltbuf, trxpos, trxreg);
	return qwc * 16;
}

void update_window(void* surface, uint32_t width, uint32_t height)
{
	WindowInfo window;
	window.type = WindowInfo::Type::Android;
	// The ANativeWindow is the window handle: VKSwapChain::CreateVulkanSurface reads window_handle for Android, and with
	// surface_handle (used on macOS only) the surface was never made, so the device creation failed without a message.
	window.window_handle = surface;
	window.surface_width = width;
	window.surface_height = height;
	// The display refresh rate, so the FIFO throttle caps to the real display instead of a fixed 60 Hz. Read outside
	// the bridge lock is fine: it is a plain value the app only ever raises to the current display rate, and the glue
	// lock below protects what the GS actually reads.
	window.surface_refresh_rate = g_refresh_rate;
	// Keep the window so set_refresh_rate() can rebuild it with a new refresh rate.
	g_window_surface = surface;
	g_window_width = width;
	g_window_height = height;
	// Set before taking the bridge lock: the glue has its own lock, and GS reads the window from it.
	pcsx2gs_glue_set_window(window);

	std::lock_guard<std::mutex> lock(g_mutex);
	if (g_open)
		GSUpdateDisplayWindow();
}

void set_aspect_ratio(int idx)
{
	std::lock_guard<std::mutex> lock(g_mutex);
	g_aspect_idx = std::clamp(idx, 0, 2);
	if (g_open)
		apply_aspect();
}

void set_refresh_rate(float rate)
{
	std::lock_guard<std::mutex> lock(g_mutex);
	if (rate <= 0.0f || rate == g_refresh_rate)
		return;
	g_refresh_rate = rate;
	if (g_open && g_window_surface)
	{
		// Rebuild the window info with the new refresh rate and push it through, so the swap chain's m_window_info
		// (and the throttle that reads it) picks up the real display rate.
		WindowInfo window;
		window.type = WindowInfo::Type::Android;
		window.window_handle = g_window_surface;
		window.surface_width = g_window_width;
		window.surface_height = g_window_height;
		window.surface_refresh_rate = rate;
		pcsx2gs_glue_set_window(window);
		GSUpdateDisplayWindow();
	}
}

void set_scale(float scale)
{
	std::lock_guard<std::mutex> lock(g_mutex);
	if (!g_open || !(scale > 0.0f))
		return;
	Pcsx2Config::GSOptions options = GSConfig;
	options.UpscaleMultiplier = std::min(scale, kMaxUpscaleMultiplier);
	GSUpdateConfig(options);
}

void set_download_mode(int mode)
{
	std::lock_guard<std::mutex> lock(g_mutex);
	if (!g_open)
		return;
	static const GSHardwareDownloadMode kModes[] = {GSHardwareDownloadMode::Enabled, GSHardwareDownloadMode::EnabledForceFull,
	                                                GSHardwareDownloadMode::NoReadbacks, GSHardwareDownloadMode::Unsynchronized,
	                                                GSHardwareDownloadMode::Disabled};
	if (mode < 0 || mode > 4)
		return;
	Pcsx2Config::GSOptions options = GSConfig;
	options.HWDownloadMode = kModes[mode];
	GSUpdateConfig(options);
}

} // namespace pcsx2gs_bridge
