#include "touch_pad.hpp"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <string>

namespace touch_pad {
namespace {

constexpr std::uint32_t rgba(int r, int g, int b, int a) {
    return static_cast<std::uint32_t>(r) | static_cast<std::uint32_t>(g) << 8 | static_cast<std::uint32_t>(b) << 16 | static_cast<std::uint32_t>(a) << 24;
}
constexpr std::uint32_t kIdle = rgba(30, 34, 46, 120), kEdge = rgba(200, 205, 220, 170), kPressed = rgba(240, 200, 110, 210),
                        kText = rgba(235, 238, 245, 235), kStick = rgba(150, 160, 185, 90), kDot = rgba(230, 236, 250, 230);

void fill(quickmenu::Picture &p, int x, int y, int w, int h, std::uint32_t color) {
    const int x0 = std::max(0, x), y0 = std::max(0, y), x1 = std::min(p.width, x + w), y1 = std::min(p.height, y + h);
    for (int j = y0; j < y1; ++j)
        std::fill(p.rgba.begin() + static_cast<std::ptrdiff_t>(j) * p.width + x0, p.rgba.begin() + static_cast<std::ptrdiff_t>(j) * p.width + x1, color);
}

// a square with a thin edge: the edge is the four sides of a bigger filled square
void box(quickmenu::Picture &p, int x, int y, int w, int h, std::uint32_t fill_color, std::uint32_t edge) {
    const int e = std::max(2, std::min(w, h) / 24);
    fill(p, x, y, w, h, edge);
    fill(p, x + e, y + e, w - 2 * e, h - 2 * e, fill_color);
}

void disc(quickmenu::Picture &p, int cx, int cy, int radius, std::uint32_t color, bool ring) {
    const int r2 = radius * radius, inner = (radius - 3) * (radius - 3);
    for (int y = cy - radius; y <= cy + radius; ++y)
        for (int x = cx - radius; x <= cx + radius; ++x) {
            if (x < 0 || y < 0 || x >= p.width || y >= p.height) continue;
            const int d = (x - cx) * (x - cx) + (y - cy) * (y - cy);
            if (d > r2) continue;
            if (ring && d < inner) continue;
            p.rgba[static_cast<std::size_t>(y) * p.width + x] = color;
        }
}

}  // namespace

Layout layout(int width, int height) {
    Layout l;
    l.width = width;
    l.height = height;
    if (width <= 0 || height <= 0) return l;
    const auto X = [&](double f) { return static_cast<int>(std::lround(f * width)); };
    const auto Y = [&](double f) { return static_cast<int>(std::lround(f * height)); };
    // shoulders at the top corners, Start, Select and Menu in the middle of the top
    l.items.push_back({L2, X(0.02), Y(0.03), X(0.12), Y(0.09), "L2"});
    l.items.push_back({L1, X(0.02), Y(0.14), X(0.12), Y(0.09), "L1"});
    l.items.push_back({R2, X(0.86), Y(0.03), X(0.12), Y(0.09), "R2"});
    l.items.push_back({R1, X(0.86), Y(0.14), X(0.12), Y(0.09), "R1"});
    l.items.push_back({Select, X(0.40), Y(0.03), X(0.08), Y(0.07), "SEL"});
    l.items.push_back({Start, X(0.52), Y(0.03), X(0.08), Y(0.07), "START"});
    l.items.push_back({Menu, X(0.46), Y(0.13), X(0.08), Y(0.07), "MENU"});
    // the D-pad and the face buttons: a cross of four squares of side s around the middle of each side
    const int s = std::max(16, std::min(X(0.075), Y(0.12)));
    const int lx = X(0.14), rx = X(0.86), cy = Y(0.50);
    l.items.push_back({Up, lx - s / 2, cy - 3 * s / 2, s, s, "^"});
    l.items.push_back({Down, lx - s / 2, cy + s / 2, s, s, "v"});
    l.items.push_back({Left, lx - 3 * s / 2, cy - s / 2, s, s, "<"});
    l.items.push_back({Right, lx + s / 2, cy - s / 2, s, s, ">"});
    l.items.push_back({Triangle, rx - s / 2, cy - 3 * s / 2, s, s, "^"});
    l.items.push_back({Cross, rx - s / 2, cy + s / 2, s, s, "X"});
    l.items.push_back({Square, rx - 3 * s / 2, cy - s / 2, s, s, "[]"});
    l.items.push_back({Circle, rx + s / 2, cy - s / 2, s, s, "O"});
    // the sticks at the bottom corners
    const int stick_radius = std::max(24, Y(0.11));
    l.left = {lx, Y(0.80), stick_radius};
    l.right = {rx, Y(0.80), stick_radius};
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
    const int text_scale = std::max(1, layout.height / 200);
    for (const Item &item : layout.items) {
        const bool down = state.pressed & (1u << item.id);
        box(out, item.x, item.y, item.w, item.h, down ? kPressed : kIdle, kEdge);
        const int text_w = static_cast<int>(std::char_traits<char>::length(item.label)) * 6 * text_scale - text_scale;
        const int text_h = 8 * text_scale;
        quickmenu::draw_text(out, item.x + (item.w - text_w) / 2, item.y + (item.h - text_h) / 2, text_scale, item.label,
                             down ? rgba(16, 16, 20, 255) : kText);
    }
    for (int side = 0; side < 2; ++side) {
        const Stick &stick = side ? layout.right : layout.left;
        const bool active = side ? state.right_active : state.left_active;
        const int sx = side ? state.rx : state.lx, sy = side ? state.ry : state.ly;
        disc(out, stick.cx, stick.cy, stick.radius, kStick, true);
        disc(out, stick.cx, stick.cy, stick.radius / 4, kStick, false);
        if (active) {
            const int dx = stick.cx + sx * stick.radius / 127, dy = stick.cy + sy * stick.radius / 127;
            disc(out, dx, dy, std::max(8, stick.radius / 3), kDot, false);
        }
    }
}

}  // namespace touch_pad
