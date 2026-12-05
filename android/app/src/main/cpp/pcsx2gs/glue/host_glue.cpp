// Host glue for PCSX2's GS on Android: the functions and data that the GS uses from PCSX2's emulator core, defined
// for this port. The list of what is needed is HOST_SYMBOLS.txt (from the link probe in CI). Most of these are empty
// on purpose: the port has no captures, dumps, in-game menu, crash reports or VM state of its own. The settings and
// the render window come from the port (set_* functions below, called by the JNI layer).
#include "Config.h"
#include "BuildVersion.h"
#include "Counters.h"
#include "Host.h"
#include "Memory.h"
#include "MTGS.h"
#include "PerformanceMetrics.h"
#include "VMManager.h"
#include "GS.h"
#include "GS/GSCapture.h"
#include "GS/GSDump.h"
#include "GS/GSPng.h"
#include "GSDumpReplayer.h"
#include "ImGui/FullscreenUI.h"
#include "ImGui/ImGuiManager.h"
#include "common/CrashHandler.h"
#include "common/FileSystem.h"
#include "common/HostSys.h"
#include "common/Image.h"

#include <android/log.h>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <vector>

#define GLUE_LOG(...) __android_log_print(ANDROID_LOG_INFO, "pcsx2gs", __VA_ARGS__)

// ---------------------------------------------------------------------------------------------------------------------
// Set by the JNI layer (set_* functions); read by the GS through the Host functions below.
// ---------------------------------------------------------------------------------------------------------------------
namespace pcsx2gs_glue
{
std::mutex g_mutex;
std::optional<WindowInfo> g_window;
double g_vertical_frequency = 59.94;
}

// Used by the JNI layer: the render window (an ANativeWindow in WindowInfo::surface_handle).
void pcsx2gs_glue_set_window(const WindowInfo& window)
{
	std::lock_guard<std::mutex> lock(pcsx2gs_glue::g_mutex);
	pcsx2gs_glue::g_window = window;
}

void pcsx2gs_glue_set_vertical_frequency(double hz)
{
	std::lock_guard<std::mutex> lock(pcsx2gs_glue::g_mutex);
	pcsx2gs_glue::g_vertical_frequency = hz;
}

// ---------------------------------------------------------------------------------------------------------------------
// Host (pcsx2/Host.h, pcsx2/GS/GS.h)
// ---------------------------------------------------------------------------------------------------------------------
namespace Host
{
std::optional<WindowInfo> AcquireRenderWindow(bool recreate_window)
{
	std::lock_guard<std::mutex> lock(pcsx2gs_glue::g_mutex);
	GLUE_LOG("AcquireRenderWindow(recreate=%d): %s", recreate_window ? 1 : 0, pcsx2gs_glue::g_window ? "window" : "no window yet");
	return pcsx2gs_glue::g_window;
}

void ReleaseRenderWindow()
{
}

void BeginPresentFrame()
{
}

void AddIconOSDMessage(std::string key, const char* icon, const std::string_view message, float duration)
{
	(void)key;
	(void)icon;
	(void)duration;
	GLUE_LOG("OSD: %.*s", static_cast<int>(message.size()), message.data());
}

void AddKeyedOSDMessage(std::string key, std::string message, float duration)
{
	(void)key;
	(void)duration;
	GLUE_LOG("OSD: %s", message.c_str());
}

void AddOSDMessage(std::string message, float duration)
{
	(void)duration;
	GLUE_LOG("OSD: %s", message.c_str());
}

// Settings: the port has no settings file yet, so the GS gets its defaults (the caller's default_value).
bool GetBaseBoolSettingValue(const char* section, const char* key, bool default_value)
{
	(void)section;
	(void)key;
	return default_value;
}

int GetBaseIntSettingValue(const char* section, const char* key, int default_value)
{
	(void)section;
	(void)key;
	return default_value;
}

bool GetBoolSettingValue(const char* section, const char* key, bool default_value)
{
	(void)section;
	(void)key;
	return default_value;
}

std::string GetStringSettingValue(const char* section, const char* key, const char* default_value)
{
	(void)section;
	(void)key;
	return default_value ? std::string(default_value) : std::string();
}

void ReportErrorAsync(const std::string_view title, const std::string_view message)
{
	GLUE_LOG("error %.*s: %.*s", static_cast<int>(title.size()), title.data(), static_cast<int>(message.size()), message.data());
}

void ReportFormattedErrorAsync(const std::string_view title, const char* format, ...)
{
	GLUE_LOG("error %.*s: %s", static_cast<int>(title.size()), title.data(), format ? format : "");
}

std::string TranslateToString(const std::string_view context, const std::string_view msg)
{
	(void)context;
	return std::string(msg);
}

std::string_view TranslateToStringView(const std::string_view context, const std::string_view msg)
{
	(void)context;
	return msg;
}
} // namespace Host

double GetVerticalFrequency()
{
	std::lock_guard<std::mutex> lock(pcsx2gs_glue::g_mutex);
	return pcsx2gs_glue::g_vertical_frequency;
}

// ---------------------------------------------------------------------------------------------------------------------
// ImGui (the in-game menu and OSD are off in the port: the calls do nothing)
// ---------------------------------------------------------------------------------------------------------------------
namespace ImGuiManager
{
bool Initialize() { return true; }
void NewFrame() {}
void ReloadFonts() {}
void RenderOSD() {}
void RequestScaleUpdate() {}
void Shutdown(bool clear_state) { (void)clear_state; }
void SkipFrame() {}
void WindowResized() {}
} // namespace ImGuiManager

namespace FullscreenUI
{
void Render() {}
} // namespace FullscreenUI

// ---------------------------------------------------------------------------------------------------------------------
// MTGS: the GS runs on the thread that calls the GS, so a call for the GS thread runs at once.
// ---------------------------------------------------------------------------------------------------------------------
namespace MTGS
{
void ApplySettings() {}
void RunOnGSThread(AsyncCallType func)
{
	if (func)
		func();
}
void ToggleSoftwareRendering() {}
void WaitGS(bool syncRegs, bool weakWait, bool isMTVU)
{
	(void)syncRegs;
	(void)weakWait;
	(void)isMTVU;
}
} // namespace MTGS

// ---------------------------------------------------------------------------------------------------------------------
// Page faults belong to the emulator's recompilers, which the port does not run here.
// ---------------------------------------------------------------------------------------------------------------------
namespace PageFaultHandler
{
HandlerResult HandlePageFault(void* exception_pc, void* fault_address, bool is_write)
{
	(void)exception_pc;
	(void)fault_address;
	(void)is_write;
	return HandlerResult::ExecuteNextHandler;
}
} // namespace PageFaultHandler

namespace SysMemory
{
u8* GetCodePtr(size_t offset)
{
	(void)offset;
	return nullptr;
}
} // namespace SysMemory

// ---------------------------------------------------------------------------------------------------------------------
// Config (pcsx2/Config.h): the GS options. The defaults are the struct's own; these functions match PCSX2's meaning.
// ---------------------------------------------------------------------------------------------------------------------
Pcsx2Config::Pcsx2Config() = default;

// Option groups: their constructors are declared in Config.h and defined in PCSX2's Config.cpp (not in the port).
// The defaults are the in-class initializers of the structs.
Pcsx2Config::AchievementsOptions::AchievementsOptions() = default;
Pcsx2Config::CpuOptions::CpuOptions() = default;
Pcsx2Config::DEV9Options::DEV9Options() = default;
Pcsx2Config::EmulationSpeedOptions::EmulationSpeedOptions() = default;
Pcsx2Config::FilenameOptions::FilenameOptions() = default;
Pcsx2Config::GamefixOptions::GamefixOptions() = default;
Pcsx2Config::PadOptions::PadOptions() = default;
Pcsx2Config::ProfilerOptions::ProfilerOptions() = default;
Pcsx2Config::SPU2Options::SPU2Options() = default;
Pcsx2Config::SavestateOptions::SavestateOptions() = default;
Pcsx2Config::SpeedhackOptions::SpeedhackOptions() = default;
Pcsx2Config::USBOptions::USBOptions() = default;
TraceLogFilters::TraceLogFilters() = default;
Pcsx2Config::RecompilerOptions::RecompilerOptions() = default;
TraceLogsEE::TraceLogsEE() = default;
TraceLogsIOP::TraceLogsIOP() = default;
TraceLogsMISC::TraceLogsMISC() = default;
Pcsx2Config EmuConfig;

const char* Pcsx2Config::GSOptions::AspectRatioNames[] = {"Auto", "4:3", "16:9"};
const char* Pcsx2Config::GSOptions::DEFAULT_CAPTURE_CONTAINER = "mp4";

Pcsx2Config::GSOptions::GSOptions()
{
}

// The names PCSX2 shows for each renderer (Config.h). The Android build has only VK and OGL in use.
const char* Pcsx2Config::GSOptions::GetRendererName(GSRendererType type)
{
	switch (type)
	{
		case GSRendererType::Auto: return "Auto";
		case GSRendererType::DX11: return "Direct3D 11";
		case GSRendererType::DX12: return "Direct3D 12";
		case GSRendererType::Metal: return "Metal";
		case GSRendererType::Null: return "Null";
		case GSRendererType::OGL: return "OpenGL";
		case GSRendererType::SW: return "Software";
		case GSRendererType::VK: return "Vulkan";
		default: return "Unknown";
	}
}

bool Pcsx2Config::GSOptions::RestartOptionsAreEqual(const GSOptions& right) const
{
	(void)right;
	return true;
}

bool Pcsx2Config::GSOptions::ShouldDump(u64 draw, int frame) const
{
	(void)draw;
	(void)frame;
	return false;
}

std::optional<bool> Pcsx2Config::GSOptions::TriStateToOptionalBoolean(int value)
{
	if (value < 0)
		return std::nullopt;
	return value != 0;
}

namespace EmuFolders
{
// Filled in by the JNI layer at start (the app's folders). Empty until then.
std::string Cache;
std::string Logs;
std::string Resources;
std::string Snapshots;
std::string Textures;
std::string Videos;
} // namespace EmuFolders

namespace BuildVersion
{
const char* GitTag = "android";
bool GitTaggedCommit = false;
int GitTagHi = 0;
int GitTagMid = 0;
int GitTagLo = 0;
const char* GitRev = "";
const char* GitHash = "";
} // namespace BuildVersion

bool FMVstarted = false;

const char* ReportInterlaceMode() { return ""; }
const char* ReportVideoMode() { return ""; }

// ---------------------------------------------------------------------------------------------------------------------
// VM state: the port runs no emulator VM, so there is no disc and no title.
// ---------------------------------------------------------------------------------------------------------------------
namespace VMManager
{
u32 GetDiscCRC() { return 0; }
std::string GetDiscSerial() { return std::string(); }
std::string GetTitle(bool prefer_en) { (void)prefer_en; return std::string("Up"); }
bool HasValidVM() { return false; }

namespace Internal
{
const std::vector<u32>& GetSoftwareRendererProcessorList()
{
	static const std::vector<u32> none;
	return none;
}
} // namespace Internal
} // namespace VMManager

// ---------------------------------------------------------------------------------------------------------------------
// Performance metrics: nothing is saved in the port.
// ---------------------------------------------------------------------------------------------------------------------
namespace PerformanceMetrics
{
void DumpSavedMetrics() {}
InternalFPSMethod GetInternalFPSMethod() { return InternalFPSMethod::None; }
bool IsSavingMetrics() { return false; }
void OnGPUPresent(float gpu_time, u64 vs_invocations, u64 ps_invocations)
{
	(void)gpu_time;
	(void)vs_invocations;
	(void)ps_invocations;
}
void SetGSSWThread(u32 index, Threading::ThreadHandle thread)
{
	(void)index;
	(void)thread;
}
void SetGSSWThreadCount(u32 count) { (void)count; }
void StartSavingMetrics(u32 seconds) { (void)seconds; }
void Update(bool gs_register_write, bool fb_blit, bool is_skipping_present)
{
	(void)gs_register_write;
	(void)fb_blit;
	(void)is_skipping_present;
}
} // namespace PerformanceMetrics

// ---------------------------------------------------------------------------------------------------------------------
// Captures and dumps: off in the port.
// ---------------------------------------------------------------------------------------------------------------------
namespace GSCapture
{
bool BeginCapture(float fps, GSVector2i recommendedResolution, float aspect, std::string filename)
{
	(void)fps; (void)recommendedResolution; (void)aspect; (void)filename;
	return false;
}
bool DeliverVideoFrame(GSTexture* stex) { (void)stex; return false; }
void EndCapture() {}
void Flush() {}
std::string GetNextCaptureFileName() { return std::string(); }
GSVector2i GetSize() { return GSVector2i(0, 0); }
bool IsCapturing() { return false; }
bool IsCapturingVideo() { return false; }
} // namespace GSCapture

std::unique_ptr<GSDumpBase> GSDumpBase::CreateUncompressedDump(
	const std::string& fn, const std::string& serial, u32 crc,
	u32 screenshot_width, u32 screenshot_height, const u32* screenshot_pixels,
	const freezeData& fd, const GSPrivRegSet* regs)
{
	(void)fn; (void)serial; (void)crc; (void)screenshot_width; (void)screenshot_height;
	(void)screenshot_pixels; (void)fd; (void)regs;
	return nullptr;
}

std::unique_ptr<GSDumpBase> GSDumpBase::CreateXzDump(
	const std::string& fn, const std::string& serial, u32 crc,
	u32 screenshot_width, u32 screenshot_height, const u32* screenshot_pixels,
	const freezeData& fd, const GSPrivRegSet* regs)
{
	(void)fn; (void)serial; (void)crc; (void)screenshot_width; (void)screenshot_height;
	(void)screenshot_pixels; (void)fd; (void)regs;
	return nullptr;
}

std::unique_ptr<GSDumpBase> GSDumpBase::CreateZstDump(
	const std::string& fn, const std::string& serial, u32 crc,
	u32 screenshot_width, u32 screenshot_height, const u32* screenshot_pixels,
	const freezeData& fd, const GSPrivRegSet* regs)
{
	(void)fn; (void)serial; (void)crc; (void)screenshot_width; (void)screenshot_height;
	(void)screenshot_pixels; (void)fd; (void)regs;
	return nullptr;
}

void GSDumpBase::ReadFIFO(u32 size) { (void)size; }
void GSDumpBase::Transfer(int index, const u8* mem, size_t size) { (void)index; (void)mem; (void)size; }
bool GSDumpBase::VSync(int field, bool last, const GSPrivRegSet* regs) { (void)field; (void)last; (void)regs; return true; }

namespace GSDumpReplayer
{
bool IsReplayingDump() { return false; }
bool IsRunner() { return false; }
void RenderUI() {}
void UpdateGSStats() {}
} // namespace GSDumpReplayer

namespace GSPng
{
bool Save(Format fmt, const std::string& file, const u8* image, int w, int h, int pitch, int compression, bool rb_swapped)
{
	(void)fmt; (void)file; (void)image; (void)w; (void)h; (void)pitch; (void)compression; (void)rb_swapped;
	return false;
}
} // namespace GSPng

// ---------------------------------------------------------------------------------------------------------------------
// Snapshots: the port does not write images.
// ---------------------------------------------------------------------------------------------------------------------
RGBA8Image::RGBA8Image() = default;
RGBA8Image::RGBA8Image(RGBA8Image&& move) : Image<u32>(std::move(move)) {}
bool RGBA8Image::SaveToFile(const char* filename, u8 quality) const
{
	(void)filename; (void)quality;
	return false;
}

// ---------------------------------------------------------------------------------------------------------------------
// Files and crashes
// ---------------------------------------------------------------------------------------------------------------------
namespace FileSystem
{
int OpenFDFileContentWithMode(const char* filename, const char* mode)
{
	(void)filename; (void)mode;
	return -1;
}
} // namespace FileSystem

namespace CrashHandler
{
void CrashSignalHandler(int signal, siginfo_t* siginfo, void* ctx)
{
	(void)siginfo; (void)ctx;
	GLUE_LOG("signal %d in the GS", signal);
}
} // namespace CrashHandler

// Storage Access Framework paths (content:// URIs): not used by the GS in the port.
std::string ResolveSafPathUriJNI(const char* relative_path, bool create)
{
	(void)create;
	return relative_path ? std::string(relative_path) : std::string();
}

// The GS asks this (GSRenderer.cpp): 0 = the default frameskip. The port's frameskip comes from the app later.
extern "C" int32_t pcsx2gs_get_frameskip(void)
{
	return 0;
}
