#pragma once

// The touch pad: a controller on the screen in the PS2 layout (D-pad, two sticks, the four face buttons, the shoulders, Start, Select)
// for a phone or a tablet, where there is no keyboard and no pad. It knows its layout and turns the fingers on the screen into the
// buttons and sticks of the game; host/window.cpp feeds it the fingers and lays its picture over the game. The positions are fractions
// of the output's size, so the layout fits any screen the window has.

#include "quickmenu.hpp"

#include <cstdint>
#include <vector>

namespace touch_pad {

enum Id : int { Up, Down, Left, Right, Cross, Circle, Square, Triangle, L1, R1, L2, R2, Start, Select, Menu, L3, R3, kIds };

// A finger on the screen, in the output's pixels.
struct Finger {
    std::int64_t id = 0;
    int x = 0, y = 0;
};

struct Item {
    Id id;
    int x, y, w, h;
    const char *label;
};

struct Stick {
    int cx, cy, radius;  // the ring the stick moves in; a finger near it (1.15 times the radius) moves it
};

struct Layout {
    int width = 0, height = 0;
    std::vector<Item> items;  // the buttons; the four D-pad arms are drawn from these, their presses come from the D-pad below
    Stick left{}, right{};
    int dpad_cx = 0, dpad_cy = 0, dpad_half = 0;  // the D-pad: its centre and half its side (0 = no D-pad)
};

// What the fingers press now: bits of Id, and each stick pushed by -127 to 127 from its middle (only when a finger is on it).
struct State {
    std::uint32_t pressed = 0;
    bool left_active = false, right_active = false;
    int lx = 0, ly = 0, rx = 0, ry = 0;
};

Layout layout(int width, int height);
State evaluate(const Layout &layout, const std::vector<Finger> &fingers);
// The pad as a picture of the output's size (straight RGBA, red in the low byte), placed at 0, 0.
void draw(const Layout &layout, const State &state, quickmenu::Picture &out);

}  // namespace touch_pad
