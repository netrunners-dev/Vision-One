#include "canvas.h"

#include <algorithm>

namespace vo {

const Glyph& Font::find(char32_t c) const {
  for (size_t i = 0; i < rangeCount; ++i)
    if (c >= ranges[i].first && c <= ranges[i].last) return glyphs[ranges[i].index + (c - ranges[i].first)];
  // The replacement character is the last glyph of the text fonts. Digits fall back to their last one too.
  const GlyphRange& last = ranges[rangeCount - 1];
  return glyphs[last.index + (last.last - last.first)];
}

bool Font::has(const std::u32string& s) const {
  return std::all_of(s.begin(), s.end(), [this](char32_t c) {
    return std::any_of(ranges, ranges + rangeCount, [c](const GlyphRange& r) { return c >= r.first && c <= r.last; });
  });
}

int Font::width(const std::u32string& s) const {
  int w = 0;
  for (const char32_t c : s) w += find(c).advance;
  return w;
}

void Canvas::clear() {
  std::fill(data_, data_ + kWidth * kHeight, 0);
  shift(0, 255);
  unclip();
}

void Canvas::clip(int x, int y, int w, int h, int fadeLeft, int fadeRight, int fadeTop, int fadeBottom) {
  x0_ = std::max(x, 0), y0_ = std::max(y, 0);
  x1_ = std::min(x + w, kWidth), y1_ = std::min(y + h, kHeight);
  fadeLeft_ = fadeLeft, fadeRight_ = fadeRight, fadeTop_ = fadeTop, fadeBottom_ = fadeBottom;
}

void Canvas::blend(int x, int y, uint16_t color, uint32_t alpha) {
  y += dy_;
  if (x < x0_ || x >= x1_ || y < y0_ || y >= y1_) return;
  if (fadeLeft_) alpha = alpha * std::min(x - x0_ + 1, fadeLeft_) / fadeLeft_;
  if (fadeRight_) alpha = alpha * std::min(x1_ - x, fadeRight_) / fadeRight_;
  if (fadeTop_) alpha = alpha * std::min(y - y0_ + 1, fadeTop_) / fadeTop_;
  if (fadeBottom_) alpha = alpha * std::min(y1_ - y, fadeBottom_) / fadeBottom_;
  alpha = alpha * alpha_ / 255;
  uint16_t& out = data_[y * kWidth + x];
  if (alpha >= 255) {
    out = color;
    return;
  }
  const auto mix = [alpha](int from, int to) { return from + (to - from) * static_cast<int>(alpha) / 255; };
  out = mix(out >> 11, color >> 11) << 11 | mix(out >> 5 & 63, color >> 5 & 63) << 5 | mix(out & 31, color & 31);
}

void Canvas::rect(int x, int y, int w, int h, uint16_t color, uint8_t alpha) {
  for (int j = y; j < y + h; ++j)
    for (int i = x; i < x + w; ++i) blend(i, j, color, alpha);
}

void Canvas::text(const Font& f, int x, int y, const std::u32string& s, uint16_t color, uint8_t alpha) {
  if (y + dy_ >= y1_ || y + dy_ + f.line + 6 < y0_) return;
  const int base = y + f.line - f.baseline;
  for (const char32_t c : s) {
    const Glyph& g = f.find(c);
    if (x + g.left < x1_ && x + g.left + g.width > x0_)
      for (int j = 0, n = 0; j < g.height; ++j)
        for (int i = 0; i < g.width; ++i, ++n) {
          const uint8_t pair = f.bits[g.offset + n / 2];
          const uint8_t cover = n % 2 ? pair & 15 : pair >> 4;
          if (cover) blend(x + g.left + i, base + g.top + j, color, cover * 17 * alpha / 255);
        }
    x += g.advance;
  }
}

void Canvas::centered(const Font& f, int y, const std::u32string& s, uint16_t color, uint8_t alpha) {
  text(f, (kWidth - f.width(s)) / 2, y, s, color, alpha);
}

}  // namespace vo
