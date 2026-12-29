// A 160x80 RGB565 frame buffer with just enough drawing for this UI. No Arduino dependency.
#pragma once

#include <cstddef>
#include <cstdint>
#include <string>

namespace vo {

constexpr int kWidth = 160;
constexpr int kHeight = 80;

struct GlyphRange {
  uint16_t first, last, index;
};
struct Font {
  uint8_t width, height, stride;
  const uint8_t* bits;
};

extern const GlyphRange kGlyphRanges[];
extern const size_t kGlyphRangeCount;
extern const Font kSmall;  // 6x13: 26 columns, 6 rows
extern const Font kLarge;  // 10x20: 16 columns, 4 rows

constexpr uint16_t rgb(uint8_t r, uint8_t g, uint8_t b) { return (r & 0xF8) << 8 | (g & 0xFC) << 3 | b >> 3; }

class Canvas {
 public:
  void clear(uint16_t color = 0) { rect(0, 0, kWidth, kHeight, color); }
  void rect(int x, int y, int w, int h, uint16_t color);
  void glyph(const Font& f, int x, int y, char32_t c, uint16_t color, int scale = 1);
  void text(const Font& f, int x, int y, const std::u32string& s, uint16_t color, int scale = 1);
  void centered(const Font& f, int y, const std::u32string& s, uint16_t color, int scale = 1);
  uint16_t pixel(int x, int y) const { return data_[y * kWidth + x]; }
  const uint16_t* data() const { return data_; }

 private:
  uint16_t data_[kWidth * kHeight] = {};
};

}  // namespace vo
