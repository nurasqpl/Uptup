// Bridge between the port's runtime and PCSX2's GS (pcsx2_gs). The port's own interface, written for this port: it
// carries only what the runtime needs now. Nothing here is PCSX2 code.
//
// Threading: every call is serialized by one mutex inside the bridge, so the GS is never entered from two threads at
// once. Calls are made on the caller's thread, not on a dedicated GS thread. Whether that is fast enough is not
// measured yet (see android/PORT_STATUS.md).
#pragma once

#include <cstdint>

namespace pcsx2gs_bridge
{

// Privileged registers at a vsync, in the PS2 map order: PMODE, SMODE1, SMODE2, SRFSH, SYNCH1, SYNCH2, SYNCV,
// DISPFB1, DISPLAY1, DISPFB2, DISPLAY2, EXTBUF, EXTDATA, EXTWRITE, BGCOLOR (address 0x12000000 + 0x10 * i).
// Then CSR (0x12001000), IMR (0x12001010), BUSDIR (0x12001040), SIGLBLID (0x12001080).
struct PrivRegs
{
	uint64_t regset1[15];
	uint64_t csr;
	uint64_t imr;
	uint64_t busdir;
	uint64_t siglblid;
};

struct OpenParams
{
	float scale;           // internal resolution multiplier (1 = native)
	bool vsync;            // true = wait for the display (FIFO), false = no wait
	bool opengl;           // true = the OpenGL ES renderer (the app's "safe compatibility" choice), false = Vulkan
};

// Folder with PCSX2's "shaders/" (must be a real file path; the APK's assets are copied here first), and the folder for
// PCSX2's caches (it must exist: the GS writes its shader and pipeline caches there and only logs a failure otherwise).
// Must be called before open().
void set_folders(const char* resources, const char* cache);

// The renderer that open() created: "Vulkan" or "OpenGL ES". Empty until open() succeeds.
const char* renderer_name();

// Creates the Vulkan device and the renderer. The render window must be set first (pcsx2gs_glue_set_window); its
// size is the window's own, not a parameter here.
// Returns false if the GS could not be opened.
bool open(const OpenParams& params);
void close();

// GIF data of one path (1 = VU1 path, 2 = VIF path 2, 3 = PATH3), whole qwords. A tag may continue into the next
// call. Each path keeps its own tag state in the GS, so the paths must not be mixed into one call.
void gif(uint32_t path, const uint8_t* data, uint32_t qwc);

// True between open() and close().
bool is_open();

// End of a field: copies the registers into the GS register block, composes the image and presents it.
void vsync(const PrivRegs& regs);

void reset(bool hardware_reset);

// Local -> host transfer that was started through gif(): reads the next qwc qwords into dst.
void read_fifo(uint8_t* dst, uint32_t qwc);

// Local -> host read of an area, without the transfer state. Returns the bytes written to dst.
uint32_t read_local(uint8_t* dst, uint32_t size, uint64_t bitbltbuf, uint64_t trxpos, uint64_t trxreg);

// The render window changed size or handle (Android surface recreated). Also re-creates the swap chain.
void update_window(void* surface, uint32_t width, uint32_t height);

// Internal resolution multiplier. Applies on the next frame.
void set_scale(float scale);

// How the GS treats textures a game reads back out of the GPU (PCSX2's Hardware Download Mode). A phone's GPU read-back
// is slow, and a game that does it every frame can spend most of a frame on it; the modes trade exactness for speed.
// The values are PCSX2's own order: 0 Enabled, 1 EnabledForceFull, 2 NoReadbacks, 3 Unsynchronized, 4 Disabled.
// Applies on the next frame.
void set_download_mode(int mode);

// Aspect ratio: 0 = 16:9, 1 = 4:3, 2 = Stretch (full screen, the device's own aspect — the app's default). Sets both
// the GS option (GSConfig.AspectRatio) and the live presentation value (EmuConfig.CurrentAspectRatio): the pinned
// tree's CalculateDrawDstRect reads the latter and never copies the former into it, so setting only GSConfig would
// not change the on-screen frame (it would stay letterboxed at the 4:3/3:2 default). Applies on the next frame.
void set_aspect_ratio(int idx);

// Display refresh rate in Hz (e.g. 60, 120). Used to cap the presentation rate (the FIFO throttle) to the real
// display rate instead of a fixed 60 Hz fallback, so a high-refresh phone is not capped below its own rate. The
// window is rebuilt so the GS picks up the new value. Applies on the next window update.
void set_refresh_rate(float rate);

} // namespace pcsx2gs_bridge
