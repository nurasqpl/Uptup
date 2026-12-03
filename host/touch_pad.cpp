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
constexpr std::uint32_t kCross = rgba(92, 140, 236, 190), kCircle = rgba(232, 84, 96, 190), kSquare = rgba(214, 112, 200, 190),
                        kTriangle = rgba(82, 196, 150, 190);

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
    Layout l;
    l.width = width;
    l.height = height;
    if (width <= 0 || height <= 0) return l;
    const auto X = [&](double f) { return static_cast<int>(std::lround(f * width)); };
    const auto Y = [&](double f) { return static_cast<int>(std::lround(f * height)); };
    // the face buttons are circles of diameter d; the D-pad arms are squares of side a. Both come from the screen's height.
    const int d = std::clamp(Y(0.13), 56, 180);
    const int a = d * 4 / 5;
    // top: shoulders at the corners, Select and Start in the middle. Menu is not up here: it opens the quick menu, which takes
    // every touch, so it sits alone at the bottom middle, away from the buttons that are pressed in a game.
    const int shoulder_w = std::clamp(X(0.14), 110, 320), shoulder_h = std::clamp(Y(0.10), 44, 120);
    l.items.push_back({L2, X(0.02), Y(0.03), shoulder_w, shoulder_h, "L2"});
    l.items.push_back({L1, X(0.02), Y(0.03) + shoulder_h + 10, shoulder_w, shoulder_h, "L1"});
    l.items.push_back({R2, width - X(0.02) - shoulder_w, Y(0.03), shoulder_w, shoulder_h, "R2"});
    l.items.push_back({R1, width - X(0.02) - shoulder_w, Y(0.03) + shoulder_h + 10, shoulder_w, shoulder_h, "R1"});
    const int pill_w = std::clamp(X(0.07), 90, 200), pill_h = std::clamp(Y(0.065), 34, 80);
    l.items.push_back({Select, X(0.40), Y(0.03), pill_w, pill_h, "Выбор"});
    l.items.push_back({Start, X(0.50), Y(0.03), pill_w, pill_h, "Старт"});
    l.items.push_back({Menu, X(0.5) - pill_w / 2, Y(0.94) - pill_h / 2, pill_w, pill_h, "Меню"});
    // the D-pad, left middle
    const int dx = X(0.13), dy = Y(0.46);
    l.items.push_back({Up, dx - a / 2, dy - a - a / 2, a, a, "\u2191"});
    l.items.push_back({Down, dx - a / 2, dy + a / 2, a, a, "\u2193"});
    l.items.push_back({Left, dx - a - a / 2, dy - a / 2, a, a, "\u2190"});
    l.items.push_back({Right, dx + a / 2, dy - a / 2, a, a, "\u2192"});
    // the face buttons, right middle: triangle on top, cross below, square left, circle right
    const int fx = X(0.86), fy = Y(0.46), off = d * 3 / 4;  // neighbours must not overlap: centres d * 0.75 * sqrt 2 apart
    l.items.push_back({Triangle, fx - d / 2, fy - off - d / 2, d, d, "\u25B3"});
    l.items.push_back({Cross, fx - d / 2, fy + off - d / 2, d, d, "\u2715"});
    l.items.push_back({Square, fx - off - d / 2, fy - d / 2, d, d, "\u25A1"});
    l.items.push_back({Circle, fx + off - d / 2, fy - d / 2, d, d, "\u25CB"});
    // the sticks at the bottom, under the D-pad and the face buttons
    const int stick_radius = std::clamp(Y(0.10), 40, 120);
    l.left = {X(0.25), Y(0.80), stick_radius};
    l.right = {X(0.75), Y(0.80), stick_radius};
    return l;
}

State evaluate(const Layout &layout, const std::vector<Finger> &fingers) {
    State st;
    for (const Finger &f : fingers) {
        for (const Item &item : layout.items) {
            const int pad = 6;  // a touch a little outside a square still presses it
            if (f.x >= item.x - pad && f.x < item.x + item.w + pad && f.y >= item.y - pad && f.y < item.y + item.h + pad) st.pressed |= 1u << item.id;
        }
        const auto push = [&](const Stick &stick, bool &active, int &sx, int &sy) {
            if (active) return;
            const double dx = f.x - stick.cx, dy = f.y - stick.cy;
            const double zone = stick.radius * 1.6;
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
        const bool face = item.id == Cross || item.id == Circle || item.id == Square || item.id == Triangle;
        const bool shoulder = item.id == L1 || item.id == L2 || item.id == R1 || item.id == R2;
        const bool pill = item.id == Select || item.id == Start || item.id == Menu;
        if (face) {
            const std::uint32_t colour = item.id == Cross ? kCross : item.id == Circle ? kCircle : item.id == Square ? kSquare : kTriangle;
            const int cx = item.x + item.w / 2, cy = item.y + item.h / 2, r = item.w / 2;
            disc(out, cx, cy, r, down ? kBodyDown : colour);
            disc(out, cx, cy, r, kEdge, std::max(2, r / 14));
            label(out, item.x, item.y, item.w, item.h, item.label, down ? kLabelDown : kLabel, r);
        } else if (shoulder || pill) {
            rounded(out, item.x, item.y, item.w, item.h, corner, down ? kBodyDown : kBody);
            rounded(out, item.x, item.y, item.w, item.h, corner, kEdge, std::max(2, item.h / 18));
            label(out, item.x, item.y, item.w, item.h, item.label, down ? kLabelDown : kLabel, item.h * 3 / 5);
        } else {  // the D-pad arms: squares with an arrow
            rounded(out, item.x, item.y, item.w, item.h, corner / 2, down ? kBodyDown : kBody);
            rounded(out, item.x, item.y, item.w, item.h, corner / 2, kEdge, std::max(2, item.h / 18));
            label(out, item.x, item.y, item.w, item.h, item.label, down ? kLabelDown : kLabel, item.h * 3 / 5);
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
