#include "quickmenu.hpp"

#include "ui_text.hpp"

#include <algorithm>
#include <cstring>

namespace quickmenu {
namespace {

// The text: DejaVu Sans through host/ui_text.cpp. The layout works in units: one unit is one window pixel at the size the panel
// is drawn at (`s`), and the letters are kEm units high at em size. kEm is the em of one unit of text, so a line is about 14 units.
constexpr int kEm = 12;

constexpr std::uint32_t rgba(int r, int g, int b, int a) {
    return static_cast<std::uint32_t>(r) | static_cast<std::uint32_t>(g) << 8 | static_cast<std::uint32_t>(b) << 16 | static_cast<std::uint32_t>(a) << 24;
}

constexpr std::uint32_t kPanel = rgba(12, 14, 20, 215), kFrame = rgba(96, 104, 124, 255), kTitle = rgba(240, 200, 110, 255),
                        kText = rgba(226, 229, 236, 255), kBar = rgba(236, 190, 88, 248), kBarText = rgba(16, 16, 20, 255),
                        kDim = rgba(140, 146, 162, 255), kBarDim = rgba(84, 62, 24, 255);

struct Canvas {
    Picture &p;
    void fill(int x, int y, int w, int h, std::uint32_t color) {
        const int x0 = std::max(0, x), y0 = std::max(0, y), x1 = std::min(p.width, x + w), y1 = std::min(p.height, y + h);
        for (int j = y0; j < y1; ++j) std::fill(p.rgba.begin() + j * p.width + x0, p.rgba.begin() + j * p.width + x1, color);
    }
    // a line of text: x, and y is the top of its line box; `s` window pixels per unit
    void text(int x, int y, int s, const std::string &line, std::uint32_t color) { ui_text::draw(p, x, y, kEm * s, line, color); }
};

// The width of a line in units (the layout's measure); a line that is too wide is cut with an ellipsis
int units(const std::string &line) { return ui_text::width(line, kEm); }

std::string fit_text(const std::string &line, int max_units) {
    if (units(line) <= max_units) return line;
    std::string out = line;
    while (!out.empty() && units(out + "...") > max_units) {
        out.pop_back();
        while (!out.empty() && (static_cast<unsigned char>(out.back()) & 0xc0) == 0x80) out.pop_back();  // whole UTF-8 letters only
    }
    return out + "...";
}

constexpr int kEntries = 11;
constexpr Command kCommands[kEntries] = {Command::resume,   Command::save,   Command::load,         Command::look,
                                         Command::scale,    Command::view_size, Command::sharp_2d,   Command::fullscreen,
                                         Command::keys,     Command::change_keys, Command::quit};
// the program's key for the same thing, shown dim at the right end of the entry
constexpr const char *kKeys[kEntries] = {"F1", "F5", "F8", "F2", "", "", "", "F11", "", "", ""};
constexpr int kVisibleRows = 11;  // lines of the keys page shown at once; the page scrolls

std::string entry_text(int i, const Values &v, bool quit_armed) {
    switch (kCommands[i]) {
    case Command::resume: return "Продолжить";
    case Command::save: return "Быстрое сохранение";
    case Command::load: return "Быстрая загрузка";
    case Command::look: return "Вид картинки:  < " + v.look + " >";
    case Command::scale: {
        const char *label = v.scale_next == 1 ? "1x (480p)" : v.scale_next == 2 ? "2x (720p)" : v.scale_next == 3 ? "3x (1080p)" : "4x (4K)";
        return std::string("Разрешение:  < ") + label + " >";
    }
    case Command::view_size: return "Размер картинки:  < " + std::to_string(v.view_percent) + "% >";
    case Command::sharp_2d: {
        static const char *const kNames[] = {"мягкий", "резкий", "самый резкий"};
        const auto name = [](int n) { return kNames[n >= 0 && n <= 2 ? n : 1]; };
        if (v.sharp_locked) return std::string("Текст и меню: ") + name(v.sharp_now) + " (задано PS2_SHARP_2D)";
        return std::string("Текст и меню:  < ") + name(v.sharp_next) + " >" + (v.sharp_next != v.sharp_now ? "  со следующего запуска" : "");
    }
    case Command::fullscreen: return std::string("Полный экран: ") + (v.fullscreen ? "вкл." : "выкл.");
    case Command::keys: return "Показать управление";
    case Command::change_keys: return "Изменить управление";
    case Command::quit: return quit_armed ? "Точно выйти?  Enter / Крест ещё раз" : "Выйти из игры";
    default: return "";
    }
}

}  // namespace

int Menu::count() const { return page_ == Page::keys ? key_rows_ + 2 : kEntries; }

void Menu::fit() {
    const int shown = std::min(key_rows_, kVisibleRows);
    if (selected_ < key_rows_) {
        if (selected_ < top_) top_ = selected_;
        if (selected_ >= top_ + shown) top_ = selected_ - shown + 1;
    }
    top_ = std::clamp(top_, 0, std::max(0, key_rows_ - shown));
}

bool Menu::back() {
    if (page_ != Page::keys) return false;
    page_ = Page::main;
    selected_ = main_selected_;
    capturing_ = false;
    defaults_armed_ = false;
    return true;
}

void Menu::open() {
    open_ = true;
    quit_armed_ = false;
    page_ = Page::main;
    capturing_ = false;
    defaults_armed_ = false;
    top_ = 0;
    selected_ = 0;  // always starts on Resume, so a second press of the key that opened it gives the game back
}

void Menu::move(int delta) {
    quit_armed_ = false;
    defaults_armed_ = false;
    const int n = count();
    selected_ = (selected_ + delta % n + n) % n;
    if (page_ == Page::keys) fit();
}

Command Menu::choose() {
    if (page_ == Page::keys) {
        if (selected_ < key_rows_) {
            capturing_ = true;
            return Command::key_edit;
        }
        if (selected_ == key_rows_) {
            if (!defaults_armed_) {
                defaults_armed_ = true;  // asks once
                return Command::none;
            }
            defaults_armed_ = false;
            return Command::key_defaults;
        }
        back();
        return Command::none;
    }
    const Command c = kCommands[selected_];
    if (c == Command::change_keys) {
        main_selected_ = selected_;
        page_ = Page::keys;
        selected_ = 0;
        top_ = 0;
        capturing_ = false;
        defaults_armed_ = false;
        return c;
    }
    if (c != Command::quit) return c;
    if (quit_armed_) return c;
    quit_armed_ = true;  // asks once
    return Command::none;
}

Command Menu::side() const {
    if (page_ == Page::keys) return Command::none;
    const Command c = kCommands[selected_];
    return c == Command::look || c == Command::scale || c == Command::view_size || c == Command::sharp_2d || c == Command::fullscreen ? c
                                                                                                                                  : Command::none;
}

bool Menu::select_at(int x, int y) {
    if (page_ == Page::keys) {
        if (capturing_ || entry_h_ <= 0 || x < entry_x_ || x >= entry_x_ + entry_w_) return false;
        int now = -1;
        if (y >= rows_y_ && y < rows_y_ + keys_shown_ * entry_h_) now = top_ + (y - rows_y_) / entry_h_;
        else if (y >= footer_y_ && y < footer_y_ + 2 * entry_h_) now = key_rows_ + (y - footer_y_) / entry_h_;
        if (now < 0) return false;
        if (now != selected_) defaults_armed_ = false;
        selected_ = now;
        return true;
    }
    if (entry_h_ <= 0 || x < entry_x_ || x >= entry_x_ + entry_w_ || y < entry_y_ || y >= entry_y_ + kEntries * entry_h_) return false;
    const int now = (y - entry_y_) / entry_h_;
    if (now != selected_) quit_armed_ = false;
    selected_ = now;
    return true;
}

void Menu::draw_keys(int window_width, int window_height, const Values &values, Picture &out) {
    static const std::string kTitleText = "Управление — игра на паузе",
                             kHint = "Enter / нажатие: изменить клавишу     Esc / Круг: назад",
                             kFixed = "Нельзя: F1 F2 F5 F8 F9 F11 (это клавиши программы)",
                             kCapture = "Нажмите клавишу или кнопку мыши... (Esc: отмена)";
    key_rows_ = static_cast<int>(values.key_rows.size());
    fit();
    const int n = key_rows_, shown = std::min(n, kVisibleRows);
    keys_shown_ = shown;
    const int pad = 10, bar_pad = 8, row = 18, gap = 6;
    const int label_w = 170;  // units: the label column, the keys start after it
    int text_units = std::max(units(kTitleText), std::max(units(kHint), units(kFixed)));
    for (const auto &r : values.key_rows) text_units = std::max(text_units, label_w + units(r.keys) + 4);
    const int units_w = 2 * pad + 2 * bar_pad + std::max(text_units, 560);
    const int units_h = pad + 16 + gap + shown * row + 3 + 2 * row + gap + 16 + gap + 16 + gap + 16 + pad;
    const int s = std::clamp(std::min(window_height * 4 / 5 / units_h, window_width * 23 / 25 / units_w), 1, 8);
    out.width = units_w * s;
    out.height = units_h * s;
    out.x = std::max(0, (window_width - out.width) / 2);
    out.y = std::max(0, (window_height - out.height) / 2);
    out.rgba.assign(static_cast<std::size_t>(out.width) * out.height, kPanel);
    Canvas c{out};
    const int frame = std::max(1, s / 2);
    c.fill(0, 0, out.width, frame, kFrame);
    c.fill(0, out.height - frame, out.width, frame, kFrame);
    c.fill(0, 0, frame, out.height, kFrame);
    c.fill(out.width - frame, 0, frame, out.height, kFrame);
    const int text_x = (pad + bar_pad) * s, inner_w = out.width - 2 * pad * s;
    const int inner_units = inner_w / s - 2 * bar_pad;
    int y = pad * s;
    c.text(text_x, y, s, kTitleText, kTitle);
    if (n > shown) {
        const std::string where = std::to_string(top_ + 1) + "-" + std::to_string(top_ + shown) + " из " + std::to_string(n);
        c.text(out.width - text_x - units(where) * s, y, s, where, kDim);
    }
    y += 16 * s + gap * s;
    c.fill(pad * s, y, inner_w, std::max(1, s / 2), kFrame);
    y += gap * s;
    entry_x_ = out.x + pad * s;
    entry_w_ = inner_w;
    entry_h_ = row * s;
    rows_y_ = out.y + y;
    const int line_top = (row * s - ui_text::line_height(kEm * s)) / 2;
    const auto line = [&](int index, const std::string &left, const std::string &right) {
        const bool lit = index == selected_;
        if (lit) c.fill(pad * s, y, inner_w, row * s, kBar);
        const std::uint32_t color = lit ? kBarText : kText;
        c.text(text_x, y + line_top, s, fit_text(left, label_w), color);
        if (!right.empty()) c.text(text_x + label_w * s, y + line_top, s, fit_text(right, inner_units - label_w - 4), color);
        y += row * s;
    };
    for (int r = 0; r < shown; ++r) {
        const int index = top_ + r;
        const Values::KeyRow &row_data = values.key_rows[index];
        if (index == selected_ && capturing_) line(index, kCapture, "");
        else line(index, row_data.label, row_data.keys);
    }
    y += 3 * s;
    footer_y_ = out.y + y;
    line(n, defaults_armed_ ? "Точно вернуть клавиши по умолчанию?  Enter / Крест ещё раз" : "Вернуть клавиши по умолчанию", "");
    line(n + 1, "Назад", "");
    y += gap * s;
    c.fill(pad * s, y, inner_w, std::max(1, s / 2), kFrame);
    y += gap * s;
    c.text(text_x, y, s, fit_text(values.key_note, inner_units), kTitle);
    y += 16 * s;
    c.text(text_x, y, s, kHint, kDim);
    y += 16 * s;
    c.text(text_x, y, s, kFixed, kDim);
}

void Menu::draw(int window_width, int window_height, const Values &values, Picture &out) {
    if (page_ == Page::keys) {
        draw_keys(window_width, window_height, values, out);
        return;
    }
    static const std::string kTitleText = "Меню — игра на паузе", kHint = "Enter / Крест: выбрать     F1 / Esc / Круг: назад";
    std::string lines[kEntries];
    int text_units = std::max(units(kTitleText), units(kHint));
    for (int i = 0; i < kEntries; ++i) {
        lines[i] = entry_text(i, values, quit_armed_);
        text_units = std::max(text_units, units(lines[i]) + 40 + units(kKeys[i]));  // room for the dim key at the right end
    }
    // everything in units first; one unit is `s` window pixels, as big as fits in about 80 % of the window
    const int pad = 10, bar_pad = 8, row = 18, gap = 6;
    const int units_w = 2 * pad + 2 * bar_pad + text_units;
    const int units_h = pad + 16 + gap + kEntries * row + gap + 16 + gap + 16 + pad;
    const int s = std::clamp(std::min(window_height * 4 / 5 / units_h, window_width * 23 / 25 / units_w), 1, 8);
    out.width = units_w * s;
    out.height = units_h * s;
    out.x = std::max(0, (window_width - out.width) / 2);
    out.y = std::max(0, (window_height - out.height) / 2);
    out.rgba.assign(static_cast<std::size_t>(out.width) * out.height, kPanel);
    Canvas c{out};
    const int frame = std::max(1, s / 2);
    c.fill(0, 0, out.width, frame, kFrame);
    c.fill(0, out.height - frame, out.width, frame, kFrame);
    c.fill(0, 0, frame, out.height, kFrame);
    c.fill(out.width - frame, 0, frame, out.height, kFrame);
    int y = pad * s;
    c.text((pad + bar_pad) * s, y, s, kTitleText, kTitle);
    y += 16 * s + gap * s;
    c.fill(pad * s, y, out.width - 2 * pad * s, std::max(1, s / 2), kFrame);
    y += gap * s;
    entry_x_ = out.x + pad * s;
    entry_y_ = out.y + y;
    entry_w_ = out.width - 2 * pad * s;
    entry_h_ = row * s;
    const int line_top = (row * s - ui_text::line_height(kEm * s)) / 2;
    for (int i = 0; i < kEntries; ++i) {
        const bool lit = i == selected_;
        if (lit) c.fill(pad * s, y, out.width - 2 * pad * s, row * s, kBar);
        c.text((pad + bar_pad) * s, y + line_top, s, lines[i], lit ? kBarText : kText);
        const std::string key = kKeys[i];
        if (!key.empty()) c.text(out.width - (pad + bar_pad) * s - units(key) * s, y + line_top, s, key, lit ? kBarDim : kDim);
        y += row * s;
    }
    y += gap * s;
    c.fill(pad * s, y, out.width - 2 * pad * s, std::max(1, s / 2), kFrame);
    y += gap * s;
    c.text((pad + bar_pad) * s, y, s, kHint, kDim);
}

void draw_text(Picture &p, int x, int y, int px, const std::string &text, std::uint32_t color) { ui_text::draw(p, x, y, px, text, color); }

void Menu::draw_stats(int window_width, int window_height, const std::string &text, Picture &out) {
    const int pad = 4;
    const int units_w = 2 * pad + units(text), units_h = 2 * pad + 16;
    const int s = std::clamp(std::min(window_height / 240, window_width * 9 / 10 / std::max(1, units_w)), 1, 4);
    out.width = units_w * s;
    out.height = units_h * s;
    out.x = 2 * s;
    out.y = 2 * s;
    out.rgba.assign(static_cast<std::size_t>(out.width) * out.height, kPanel);
    Canvas c{out};
    c.text(pad * s, pad * s, s, text, kText);
}

void Menu::draw_note(int window_width, int window_height, const std::string &text, Picture &out) {
    const int pad = 8;
    const int units_w = 2 * pad + units(text), units_h = 2 * pad + 16;
    const int s = std::clamp(std::min(window_height / 240, window_width * 9 / 10 / std::max(1, units_w)), 1, 6);
    out.width = units_w * s;
    out.height = units_h * s;
    out.x = std::max(0, (window_width - out.width) / 2);
    out.y = std::max(0, window_height / 20);
    out.rgba.assign(static_cast<std::size_t>(out.width) * out.height, kPanel);
    Canvas c{out};
    const int frame = std::max(1, s / 2);
    c.fill(0, 0, out.width, frame, kFrame);
    c.fill(0, out.height - frame, out.width, frame, kFrame);
    c.fill(0, 0, frame, out.height, kFrame);
    c.fill(out.width - frame, 0, frame, out.height, kFrame);
    c.text(pad * s, pad * s, s, text, kTitle);
}

}  // namespace quickmenu
