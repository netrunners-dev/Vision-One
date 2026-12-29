// A 160x80 RGB565 frame buffer with smooth text. No Arduino dependency.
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
struct Glyph {
  uint32_t offset;    // into Font::bits
  int8_t left, top;   // from the pen position on the baseline
  uint8_t width, height, advance;
};
struct Font {
  uint8_t line, baseline;
  uint8_t rangeCount;
  const GlyphRange* ranges;
  const Glyph* glyphs;
  const uint8_t* bits;  // 4-bit coverage

  const Glyph& find(char32_t c) const;
  bool has(const std::u32string& s) const;
  int width(const std::u32string& s) const;
};

extern const Font kSmall;  // secondary text
extern const Font kText;   // reading text, four lines
// The brand font, for large numbers and titles. It has capitals in place of small letters, and no Cyrillic.
extern const Font kClock;  // digits, 30 pixels high
extern const Font kCode;   // numbers, 20 pixels high, and the letters of ONE
extern const Font kTitle;  // 12 pixels high

constexpr uint16_t rgb(uint8_t r, uint8_t g, uint8_t b) { return (r & 0xF8) << 8 | (g & 0xFC) << 3 | b >> 3; }

class Canvas {
 public:
  void clear();
  void rect(int x, int y, int w, int h, uint16_t color, uint8_t alpha = 255);
  // y is the top of the line.
  void text(const Font& f, int x, int y, const std::u32string& s, uint16_t color, uint8_t alpha = 255);
  void centered(const Font& f, int y, const std::u32string& s, uint16_t color, uint8_t alpha = 255);

  // Everything drawn after this moves by `dy` and is multiplied by `alpha`.
  void shift(int dy, uint8_t alpha) { dy_ = dy, alpha_ = alpha; }
  // Limits drawing to a box. Its edges can fade out over a number of pixels.
  void clip(int x, int y, int w, int h, int fadeLeft = 0, int fadeRight = 0, int fadeTop = 0, int fadeBottom = 0);
  void unclip() { clip(0, 0, kWidth, kHeight); }

  uint16_t pixel(int x, int y) const { return data_[y * kWidth + x]; }
  const uint16_t* data() const { return data_; }

 private:
  void blend(int x, int y, uint16_t color, uint32_t alpha);
  uint16_t data_[kWidth * kHeight] = {};
  int dy_ = 0;
  uint8_t alpha_ = 255;
  int x0_ = 0, y0_ = 0, x1_ = kWidth, y1_ = kHeight, fadeLeft_ = 0, fadeRight_ = 0, fadeTop_ = 0, fadeBottom_ = 0;
};

}  // namespace vo
