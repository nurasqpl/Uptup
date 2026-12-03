#include "touch_pad.hpp"

#include "ui_text.hpp"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <string>

namespace touch_pad {
namespace {

constexpr std::uint32_t rgba(int r, int g, int b, int a) {
    return static_cast<std::uint32_t>(r) | static_cast<std::uint32_t>(g) << 8 | static_cast<std::uint32_t>(b) << 16 | static_cast<std::uint32_t>(a) << 24;
}

// The PlayStation colours of the face buttons, a dark body for the rest, the light that marks a press
constexpr std::uint32_t kBody = rgba(28, 32, 44, 150), kBodyDown = rgba(236, 196, 100, 225), kEdge = rgba(210, 216, 232, 150),
                        kLabel = rgba(240, 243, 250, 235), kLabelDown = rgba(20, 22, 28, 255), kStick = rgba(150, 160, 190, 120),
                        kKnob = rgba(235, 240, 252, 210), kKnobDown = rgba(255, 240, 200, 240);
constexpr std::uint32_t kFaceBody = rgba(22, 25, 36, 205);  // the dark disc behind a face symbol, as on the classic pad
constexpr std::uint32_t kCross = rgba(92, 140, 236, 230), kCircle = rgba(232, 84, 96, 230), kSquare = rgba(214, 112, 200, 230),
                        kTriangle = rgba(82, 196, 150, 230), kStickClick = rgba(120, 126, 150, 190);

// one pixel of the picture; the picture is straight alpha, so a source over an empty pixel is just the source
void put(quickmenu::Picture &p, int x, int y, std::uint32_t color) {
    if (x < 0 || y < 0 || x >= p.width || y >= p.height) return;
    std::uint32_t &dst = p.rgba[static_cast<std::size_t>(y) * p.width + x];
    const int sa = static_cast<int>(color >> 24), da = static_cast<int>(dst >> 24);
    if (sa == 0) return;
    const int oa = sa + da * (255 - sa) / 255;
    const auto mix = [&](int shift) {
        const int s = static_cast<int>((color >> shift) & 0xff), d = static_cast<int>((dst >> shift) & 0xff);
        return (s * sa + d * da * (255 - sa) / 255) / oa;
    };
    dst = static_cast<std::uint32_t>(mix(0)) | static_cast<std::uint32_t>(mix(8)) << 8 | static_cast<std::uint32_t>(mix(16)) << 16 |
          static_cast<std::uint32_t>(oa) << 24;
}

// A filled disc (or a ring of the given thickness when `ring` is set).
void disc(quickmenu::Picture &p, int cx, int cy, int radius, std::uint32_t color, int ring = 0) {
    const int r2 = radius * radius, inner = (radius - ring) * (radius - ring);
    for (int y = cy - radius; y <= cy + radius; ++y)
        for (int x = cx - radius; x <= cx + radius; ++x) {
            const int d = (x - cx) * (x - cx) + (y - cy) * (y - cy);
            if (d > r2 || (ring && d < inner)) continue;
            put(p, x, y, color);
        }
}

// A thick line (a capsule): every pixel within `half` of the segment from (x0, y0) to (x1, y1).
void segment(quickmenu::Picture &p, double x0, double y0, double x1, double y1, double half, std::uint32_t color) {
    const int minx = static_cast<int>(std::floor(std::min(x0, x1) - half)), maxx = static_cast<int>(std::ceil(std::max(x0, x1) + half));
    const int miny = static_cast<int>(std::floor(std::min(y0, y1) - half)), maxy = static_cast<int>(std::ceil(std::max(y0, y1) + half));
    const double dx = x1 - x0, dy = y1 - y0, len2 = std::max(1e-9, dx * dx + dy * dy);
    for (int y = miny; y <= maxy; ++y)
        for (int x = minx; x <= maxx; ++x) {
            const double t = std::clamp(((x - x0) * dx + (y - y0) * dy) / len2, 0.0, 1.0);
            const double ex = x0 + t * dx - x, ey = y0 + t * dy - y;
            if (ex * ex + ey * ey <= half * half) put(p, x, y, color);
        }
}

// A filled triangle: the pixels inside (or on) its three sides.
void triangle(quickmenu::Picture &p, double ax, double ay, double bx, double by, double cx, double cy, std::uint32_t color) {
    const int minx = static_cast<int>(std::floor(std::min({ax, bx, cx}))), maxx = static_cast<int>(std::ceil(std::max({ax, bx, cx})));
    const int miny = static_cast<int>(std::floor(std::min({ay, by, cy}))), maxy = static_cast<int>(std::ceil(std::max({ay, by, cy})));
    for (int y = miny; y <= maxy; ++y)
        for (int x = minx; x <= maxx; ++x) {
            const double e1 = (bx - ax) * (y - ay) - (by - ay) * (x - ax);
            const double e2 = (cx - bx) * (y - by) - (cy - by) * (x - bx);
            const double e3 = (ax - cx) * (y - cy) - (ay - cy) * (x - cx);
            const bool neg = e1 < 0 || e2 < 0 || e3 < 0, pos = e1 > 0 || e2 > 0 || e3 > 0;
            if (!(neg && pos)) put(p, x, y, color);
        }
}

// The PlayStation symbol of a face button drawn as lines, so it looks the same on every phone (no font needed): a triangle, a
// circle ring, a cross and a square, `s` the half size of the symbol and `t` the stroke's width.
void symbol(quickmenu::Picture &p, Id id, int cx, int cy, int r, std::uint32_t color) {
    const double s = r * 0.40, t = std::max(2.0, r / 6.0), h = t / 2.0;
    if (id == Cross) {
        segment(p, cx - s, cy - s, cx + s, cy + s, h, color);
        segment(p, cx + s, cy - s, cx - s, cy + s, h, color);
    } else if (id == Square) {
        segment(p, cx - s, cy - s, cx + s, cy - s, h, color);
        segment(p, cx + s, cy - s, cx + s, cy + s, h, color);
        segment(p, cx + s, cy + s, cx - s, cy + s, h, color);
        segment(p, cx - s, cy + s, cx - s, cy - s, h, color);
    } else if (id == Circle) {
        disc(p, cx, cy, static_cast<int>(std::lround(s * 1.2)), color, static_cast<int>(std::lround(t)));
    } else if (id == Triangle) {
        const double top = cy - s * 1.15, low = cy + s * 0.85, wide = s * 1.2;
        segment(p, cx, top, cx + wide, low, h, color);
        segment(p, cx + wide, low, cx - wide, low, h, color);
        segment(p, cx - wide, low, cx, top, h, color);
    }
}

// A D-pad arm's arrow: a triangle pointing out of the middle of the pad, `size` from its centre to the tip.
void arrow(quickmenu::Picture &p, Id id, int cx, int cy, double size, std::uint32_t color) {
    double dx = 0, dy = 0;
    if (id == Up) dy = -1;
    else if (id == Down) dy = 1;
    else if (id == Left) dx = -1;
    else dx = 1;
    const double tx = cx + dx * size, ty = cy + dy * size;                       // the tip
    const double bx = cx - dx * size * 0.45, by = cy - dy * size * 0.45;         // the middle of the base
    const double px = -dy * size * 0.85, py = dx * size * 0.85;                  // half of the base, across
    triangle(p, tx, ty, bx + px, by + py, bx - px, by - py, color);
}

// A rounded rectangle: the corner radius is `r`; `ring` draws only its edge.
void rounded(quickmenu::Picture &p, int x, int y, int w, int h, int r, std::uint32_t color, int ring = 0) {
    r = std::clamp(r, 0, std::min(w, h) / 2);
    for (int j = y; j < y + h; ++j)
        for (int i = x; i < x + w; ++i) {
            // the corner squares are cut by circles of radius r
            int dx = 0, dy = 0;
            if (i < x + r) dx = x + r - i;
            else if (i >= x + w - r) dx = i - (x + w - r - 1);
            if (j < y + r) dy = y + r - j;
            else if (j >= y + h - r) dy = j - (y + h - r - 1);
            if (dx > 0 && dy > 0 && dx * dx + dy * dy > r * r) continue;
            if (ring) {
                const bool edge = i < x + ring || i >= x + w - ring || j < y + ring || j >= y + h - ring;
                if (!edge) continue;
            }
            put(p, i, j, color);
        }
}

// a text label in the middle of the box (x, y, w, h), its em size chosen to fit it
void label(quickmenu::Picture &p, int x, int y, int w, int h, const std::string &text, std::uint32_t color, int max_em) {
    int em = std::min(max_em, h * 2 / 5);
    while (em > 8 && ui_text::width(text, em) > w * 9 / 10) --em;
    const int tw = ui_text::width(text, em), th = ui_text::line_height(em);
    ui_text::draw(p, x + (w - tw) / 2, y + (h - th) / 2, em, text, color);
}

}  // namespace

Layout layout(int width, int height) {
    // The positions and sizes are those of the default landscape layout of ARMSX2 (GPL-3.0), TouchLayout.default() in
    // platforms/android/app/src/main/java/com/armsx2/ui/touch/TouchControls.kt: the positions are the centres as fractions of
    // the screen, the sizes are diameters in dp. A dp here is height / 411 pixels (a landscape phone is about 411 dp high).
    Layout l;
    l.width = width;
    l.height = height;
    if (width <= 0 || height <= 0) return l;
    const double dp = height / 411.0;
    const auto cx_of = [&](double f) { return std::lround(f * width); };
    const auto cy_of = [&](double f) { return std::lround(f * height); };
    const auto px = [&](double size_dp) { return static_cast<int>(std::lround(size_dp * dp)); };
    // a square of side d centred on (cx, cy): buttons are circles of this diameter, the shape the hit test uses
    const auto square = [&](Id id, double fx, double fy, double size_dp, const char *label) {
        const int d = px(size_dp), x = static_cast<int>(cx_of(fx)), y = static_cast<int>(cy_of(fy));
        l.items.push_back({id, x - d / 2, y - d / 2, d, d, label});
    };
    // shoulders: left column and right column, L2 / R2 above L1 / R1
    square(L2, 0.08, 0.10, 56, "L2");
    square(L1, 0.08, 0.23, 56, "L1");
    square(R2, 0.92, 0.10, 56, "R2");
    square(R1, 0.92, 0.23, 56, "R1");
    // the menu (ARMSX2's pause button) in the top right corner; the Back key of the phone opens the quick menu too
    square(Menu, 0.83, 0.055, 48, "Меню");
    // Select and Start at the bottom middle
    square(Select, 0.45, 0.92, 48, "Выбор");
    square(Start, 0.55, 0.92, 48, "Старт");
    // the D-pad: a cross whose arms are halves of its box (150 dp), each arm touching the centre
    {
        const double box = 150 * dp, arm = box / 2;
        const int cx = static_cast<int>(cx_of(0.10)), cy = static_cast<int>(cy_of(0.55)), a = static_cast<int>(std::lround(arm));
        l.items.push_back({Up, cx - a / 2, cy - a, a, a, "\u2191"});
        l.items.push_back({Down, cx - a / 2, cy, a, a, "\u2193"});
        l.items.push_back({Left, cx - a, cy - a / 2, a, a, "\u2190"});
        l.items.push_back({Right, cx, cy - a / 2, a, a, "\u2192"});
        l.dpad_cx = cx;
        l.dpad_cy = cy;
        l.dpad_half = a;
    }
    // the face buttons: triangle top, square left, circle right, cross below
    square(Triangle, 0.86, 0.45, 58, "\u25B3");
    square(Square, 0.80, 0.55, 58, "\u25A1");
    square(Circle, 0.92, 0.55, 58, "\u25CB");
    square(Cross, 0.86, 0.65, 58, "\u2715");
    // the sticks (130 dp), and their clicks L3 / R3 at the outer lower corners of them
    const int stick_radius = static_cast<int>(std::lround(65 * dp));
    l.left = {static_cast<int>(cx_of(0.28)), static_cast<int>(cy_of(0.80)), stick_radius};
    l.right = {static_cast<int>(cx_of(0.72)), static_cast<int>(cy_of(0.80)), stick_radius};
    square(L3, 0.18, 0.93, 42, "L3");
    square(R3, 0.82, 0.93, 42, "R3");
    return l;
}

// The D-pad as ARMSX2 has it (its dpadStateAt): the directions a touch at (dx, dy) from the centre presses. A small middle
// registers nothing; outside it, the axis that is at least 0.55 of the other one counts too, so a press near a diagonal presses both.
std::uint32_t dpad_bits(double dx, double dy, double half) {
    if (std::hypot(dx, dy) < half * 0.08) return 0;
    const double ax = std::abs(dx), ay = std::abs(dy);
    const bool keep_x = ax >= ay * 0.55, keep_y = ay >= ax * 0.55;
    std::uint32_t bits = 0;
    if (keep_y && dy < 0) bits |= 1u << Up;
    if (keep_y && dy > 0) bits |= 1u << Down;
    if (keep_x && dx < 0) bits |= 1u << Left;
    if (keep_x && dx > 0) bits |= 1u << Right;
    return bits;
}

State evaluate(const Layout &layout, const std::vector<Finger> &fingers) {
    State st;
    for (const Finger &f : fingers) {
        for (const Item &item : layout.items) {
            if (item.id == Up || item.id == Down || item.id == Left || item.id == Right) continue;  // the D-pad below
            const int pad = 6;  // a touch a little outside a square still presses it
            if (f.x >= item.x - pad && f.x < item.x + item.w + pad && f.y >= item.y - pad && f.y < item.y + item.h + pad) st.pressed |= 1u << item.id;
        }
        if (layout.dpad_half > 0) {
            const double dx = f.x - layout.dpad_cx, dy = f.y - layout.dpad_cy;
            if (std::abs(dx) <= layout.dpad_half && std::abs(dy) <= layout.dpad_half) st.pressed |= dpad_bits(dx, dy, layout.dpad_half);
        }
        const auto push = [&](const Stick &stick, bool &active, int &sx, int &sy) {
            if (active) return;
            const double dx = f.x - stick.cx, dy = f.y - stick.cy;
            const double zone = stick.radius * 1.15;
            if (dx * dx + dy * dy > zone * zone) return;
            active = true;
            const double len = std::sqrt(dx * dx + dy * dy);
            const double k = len > stick.radius ? stick.radius / len : 1.0;
            sx = static_cast<int>(std::lround(dx * k / stick.radius * 127.0));
            sy = static_cast<int>(std::lround(dy * k / stick.radius * 127.0));
        };
        push(layout.left, st.left_active, st.lx, st.ly);
        push(layout.right, st.right_active, st.rx, st.ry);
    }
    return st;
}

void draw(const Layout &layout, const State &state, quickmenu::Picture &out) {
    out.width = layout.width;
    out.height = layout.height;
    out.x = 0;
    out.y = 0;
    out.rgba.assign(static_cast<std::size_t>(out.width) * out.height, 0u);
    if (out.width <= 0 || out.height <= 0) return;
    const int corner = std::max(8, layout.height / 40);
    for (const Item &item : layout.items) {
        const bool down = state.pressed & (1u << item.id);
        const bool face = item.id == Cross || item.id == Circle || item.id == Square || item.id == Triangle || item.id == L3 || item.id == R3;
        const bool shoulder = item.id == L1 || item.id == L2 || item.id == R1 || item.id == R2;
        const bool pill = item.id == Select || item.id == Start || item.id == Menu;
        if (face && (item.id == L3 || item.id == R3)) {  // the stick clicks have no symbol: a grey disc with its name
            const int cx = item.x + item.w / 2, cy = item.y + item.h / 2, r = item.w / 2;
            disc(out, cx, cy, r, down ? kBodyDown : kStickClick);
            disc(out, cx, cy, r, kEdge, std::max(2, r / 14));
            label(out, item.x, item.y, item.w, item.h, item.label, down ? kLabelDown : kLabel, r);
        } else if (face) {  // the classic face buttons: a dark disc, the coloured symbol on it (dark when pressed)
            const std::uint32_t colour = item.id == Cross ? kCross : item.id == Circle ? kCircle : item.id == Square ? kSquare : kTriangle;
            const int cx = item.x + item.w / 2, cy = item.y + item.h / 2, r = item.w / 2;
            disc(out, cx, cy, r, down ? kBodyDown : kFaceBody);
            disc(out, cx, cy, r, kEdge, std::max(2, r / 14));
            symbol(out, item.id, cx, cy, r, down ? kLabelDown : colour);
        } else if (shoulder || pill) {
            rounded(out, item.x, item.y, item.w, item.h, corner, down ? kBodyDown : kBody);
            rounded(out, item.x, item.y, item.w, item.h, corner, kEdge, std::max(2, item.h / 18));
            label(out, item.x, item.y, item.w, item.h, item.label, down ? kLabelDown : kLabel, item.h * 3 / 5);
        } else {  // the D-pad arms: the classic cross, each arm with its arrow (dark when pressed)
            rounded(out, item.x, item.y, item.w, item.h, corner / 2, down ? kBodyDown : kBody);
            rounded(out, item.x, item.y, item.w, item.h, corner / 2, kEdge, std::max(2, item.h / 18));
            arrow(out, item.id, item.x + item.w / 2, item.y + item.h / 2, std::min(item.w, item.h) * 0.26, down ? kLabelDown : kLabel);
        }
    }
    for (int side = 0; side < 2; ++side) {
        const Stick &stick = side ? layout.right : layout.left;
        const bool active = side ? state.right_active : state.left_active;
        const int sx = side ? state.rx : state.lx, sy = side ? state.ry : state.ly;
        disc(out, stick.cx, stick.cy, stick.radius, kStick);
        disc(out, stick.cx, stick.cy, stick.radius, kEdge, std::max(2, stick.radius / 16));
        const int knob_r = std::max(14, stick.radius / 3);
        const int kx = stick.cx + sx * stick.radius / 127, ky = stick.cy + sy * stick.radius / 127;
        disc(out, kx, ky, knob_r, active ? kKnobDown : kKnob);
    }
}

}  // namespace touch_pad
