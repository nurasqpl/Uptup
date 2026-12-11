#pragma once

// Text for the panels the program draws on the picture: the quick menu, its keys page, the notes, the frame counter and the touch pad's
// labels. The font is DejaVu Sans (a subset with Latin, Cyrillic and a few symbols, built into the program by scripts/make_ui_font.py),
// drawn with stb_truetype (host/stb_truetype.h, public domain). Sizes are the font's em in pixels: a line of text is about 1.16 em high.

#include "quickmenu.hpp"

#include <cstdint>
#include <string>

namespace ui_text {

// The width in pixels of a line at the em size `px`.
int width(const std::string &utf8, int px);
// The height of a line box at `px`, and the distance from its top to the baseline.
int line_height(int px);
int ascent(int px);
// Draws the line with its line box top at y (in the picture's pixels), blending over what is there (straight alpha).
void draw(quickmenu::Picture &p, int x, int y, int px, const std::string &utf8, std::uint32_t color);

}  // namespace ui_text
