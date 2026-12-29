#include "canvas.h"

#include <algorithm>

namespace vo {

void Canvas::rect(int x, int y, int w, int h, uint16_t color) {
  const int x1 = std::min(x + w, kWidth), y1 = std::min(y + h, kHeight);
  x = std::max(x, 0);
  for (y = std::max(y, 0); y < y1; ++y)
    for (int i = x; i < x1; ++i) data_[y * kWidth + i] = color;
}

void Canvas::glyph(const Font& f, int x, int y, char32_t c, uint16_t color, int scale) {
  if (x >= kWidth || y >= kHeight || x + f.width * scale <= 0 || y + f.height * scale <= 0) return;
  size_t index = 0;
  bool found = false;
  for (size_t i = 0; i < kGlyphRangeCount && !found; ++i) {
    const GlyphRange& r = kGlyphRanges[i];
    if (c >= r.first && c <= r.last) index = r.index + (c - r.first), found = true;
  }
  if (!found) index = '?' - 0x20;
  const uint8_t* bits = f.bits + index * f.height * f.stride;
  for (int row = 0; row < f.height; ++row)
    for (int col = 0; col < f.width; ++col)
      if (bits[row * f.stride + col / 8] & (0x80 >> (col % 8))) rect(x + col * scale, y + row * scale, scale, scale, color);
}

void Canvas::text(const Font& f, int x, int y, const std::u32string& s, uint16_t color, int scale) {
  for (const char32_t c : s) {
    glyph(f, x, y, c, color, scale);
    x += f.width * scale;
  }
}

void Canvas::centered(const Font& f, int y, const std::u32string& s, uint16_t color, int scale) {
  text(f, (kWidth - static_cast<int>(s.size()) * f.width * scale) / 2, y, s, color, scale);
}

}  // namespace vo
