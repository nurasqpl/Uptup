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
#include <cstring>
#include <mutex>
#include <string>

// From host_glue.cpp: the render window that Host::AcquireRenderWindow returns.
void pcsx2gs_glue_set_window(const WindowInfo& window);

// The GS's privileged-register block (GS.h declares it; the bridge owns it, since it is what it hands to GSopen).
alignas(16) u8 g_RealGSMem[Ps2MemSize::GSregs] = {};

namespace pcsx2gs_bridge
{
namespace
{

std::mutex g_mutex;
bool g_open = false;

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
	Pcsx2Config::GSOptions options;
	options.Renderer = GSRendererType::VK;
	options.UpscaleMultiplier = params.scale;

	const GSVSyncMode vsync = params.vsync ? GSVSyncMode::FIFO : GSVSyncMode::Disabled;
	g_open = GSopen(options, GSRendererType::VK, g_RealGSMem, vsync, false);
	return g_open;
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
	// Set before taking the bridge lock: the glue has its own lock, and GS reads the window from it.
	pcsx2gs_glue_set_window(window);

	std::lock_guard<std::mutex> lock(g_mutex);
	if (g_open)
		GSUpdateDisplayWindow();
}

void set_scale(float scale)
{
	std::lock_guard<std::mutex> lock(g_mutex);
	if (!g_open || !(scale > 0.0f))
		return;
	Pcsx2Config::GSOptions options = GSConfig;
	options.UpscaleMultiplier = scale;
	GSUpdateConfig(options);
}

} // namespace pcsx2gs_bridge
