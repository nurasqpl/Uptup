// ImGui configuration for PCSX2's GS in the Android port (IMGUI_USER_CONFIG).
// PCSX2's own imconfig.h is included first; then FreeType is turned off (it is not built here) and ImGui's built-in
// stb_truetype font loader is used instead.
#pragma once

#include "imconfig.h"

#undef IMGUI_ENABLE_FREETYPE
#define IMGUI_ENABLE_STB_TRUETYPE
