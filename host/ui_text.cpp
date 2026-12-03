#include "ui_text.hpp"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <map>
#include <mutex>
#include <vector>

// stb_truetype is public domain; the header is the one from github.com/nothings/stb (see host/stb_truetype.h).
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wunused-function"
#pragma GCC diagnostic ignored "-Wextra"
#define STB_TRUETYPE_IMPLEMENTATION
#define STBTT_STATIC
#include "stb_truetype.h"
#pragma GCC diagnostic pop

namespace ui_text {
extern const unsigned char kFontData[];
extern const unsigned int kFontSize;

namespace {

struct Glyph {
    int w = 0, h = 0, xoff = 0, yoff = 0, advance = 0;
    std::vector<unsigned char> alpha;  // w * h coverage, 0 to 255
};

struct Font {
    stbtt_fontinfo info{};
    bool ok = false;
    std::map<std::uint64_t, Glyph> glyphs;  // (code point, em size) -> glyph
};

Font &font() {
    static Font f;
    static std::once_flag once;
    std::call_once(once, [] { f.ok = stbtt_InitFont(&f.info, kFontData, 0) != 0; });
    return f;
}

// the code points of a UTF-8 string; a broken byte is a question mark
std::vector<int> code_points(const std::string &s) {
    std::vector<int> out;
    for (std::size_t i = 0; i < s.size();) {
        const unsigned char c = static_cast<unsigned char>(s[i]);
        int cp = '?', len = 1;
        if (c < 0x80) {
            cp = c;
        } else if ((c >> 5) == 0x6 && i + 1 < s.size()) {
            cp = ((c & 0x1f) << 6) | (s[i + 1] & 0x3f);
            len = 2;
        } else if ((c >> 4) == 0xe && i + 2 < s.size()) {
            cp = ((c & 0x0f) << 12) | ((s[i + 1] & 0x3f) << 6) | (s[i + 2] & 0x3f);
            len = 3;
        } else if ((c >> 3) == 0x1e && i + 3 < s.size()) {
            cp = ((c & 0x07) << 18) | ((s[i + 1] & 0x3f) << 12) | ((s[i + 2] & 0x3f) << 6) | (s[i + 3] & 0x3f);
            len = 4;
        }
        out.push_back(cp);
        i += static_cast<std::size_t>(len);
    }
    return out;
}

const Glyph &glyph(Font &f, int cp, int px) {
    const std::uint64_t key = (static_cast<std::uint64_t>(cp) << 16) | static_cast<std::uint64_t>(px);
    auto it = f.glyphs.find(key);
    if (it != f.glyphs.end()) return it->second;
    Glyph g;
    const float scale = stbtt_ScaleForMappingEmToPixels(&f.info, static_cast<float>(px));
    int adv = 0, lsb = 0;
    stbtt_GetCodepointHMetrics(&f.info, cp, &adv, &lsb);
    g.advance = static_cast<int>(std::lround(adv * scale));
    int w = 0, h = 0, xo = 0, yo = 0;
    unsigned char *bitmap = stbtt_GetCodepointBitmap(&f.info, scale, scale, cp, &w, &h, &xo, &yo);
    if (bitmap) {
        g.w = w;
        g.h = h;
        g.xoff = xo;
        g.yoff = yo;
        g.alpha.assign(bitmap, bitmap + static_cast<std::size_t>(w) * h);
        stbtt_FreeBitmap(bitmap, nullptr);
    }
    return f.glyphs.emplace(key, std::move(g)).first->second;
}

}  // namespace

int width(const std::string &utf8, int px) {
    Font &f = font();
    if (!f.ok || px <= 0) return 0;
    int total = 0;
    for (int cp : code_points(utf8)) total += glyph(f, cp, px).advance;
    return total;
}

int line_height(int px) {
    Font &f = font();
    if (!f.ok || px <= 0) return px;
    int asc = 0, desc = 0, gap = 0;
    stbtt_GetFontVMetrics(&f.info, &asc, &desc, &gap);
    return static_cast<int>(std::lround((asc - desc + gap) * stbtt_ScaleForMappingEmToPixels(&f.info, static_cast<float>(px))));
}

int ascent(int px) {
    Font &f = font();
    if (!f.ok || px <= 0) return px;
    int asc = 0, desc = 0, gap = 0;
    stbtt_GetFontVMetrics(&f.info, &asc, &desc, &gap);
    return static_cast<int>(std::lround(asc * stbtt_ScaleForMappingEmToPixels(&f.info, static_cast<float>(px))));
}

void draw(quickmenu::Picture &p, int x, int y, int px, const std::string &utf8, std::uint32_t color) {
    Font &f = font();
    if (!f.ok || px <= 0 || p.width <= 0 || p.height <= 0) return;
    const int base = y + ascent(px);
    const int sr = static_cast<int>(color & 0xff), sg = static_cast<int>((color >> 8) & 0xff), sb = static_cast<int>((color >> 16) & 0xff),
              sa0 = static_cast<int>(color >> 24);
    int pen = x;
    for (int cp : code_points(utf8)) {
        const Glyph &g = glyph(f, cp, px);
        for (int j = 0; j < g.h; ++j) {
            const int py = base + g.yoff + j;
            if (py < 0 || py >= p.height) continue;
            for (int i = 0; i < g.w; ++i) {
                const int ppx = pen + g.xoff + i;
                if (ppx < 0 || ppx >= p.width) continue;
                const int cover = g.alpha[static_cast<std::size_t>(j) * g.w + i];
                if (!cover) continue;
                std::uint32_t &dst = p.rgba[static_cast<std::size_t>(py) * p.width + ppx];
                // straight-alpha "over": the source has alpha sa, the destination da
                const int sa = cover * sa0 / 255;
                const int dr = static_cast<int>(dst & 0xff), dg = static_cast<int>((dst >> 8) & 0xff), db = static_cast<int>((dst >> 16) & 0xff),
                          da = static_cast<int>(dst >> 24);
                const int oa = sa + da * (255 - sa) / 255;
                if (oa <= 0) continue;
                const auto mix = [&](int s, int d) {
                    return (s * sa + d * da * (255 - sa) / 255) / oa;
                };
                dst = static_cast<std::uint32_t>(mix(sr, dr)) | static_cast<std::uint32_t>(mix(sg, dg)) << 8 |
                      static_cast<std::uint32_t>(mix(sb, db)) << 16 | static_cast<std::uint32_t>(oa) << 24;
            }
        }
        pen += g.advance;
    }
}

}  // namespace ui_text
