#include "canvas.h"

#include <algorithm>
#include <cmath>

namespace vo {

const Glyph& Font::find(char32_t c) const {
  for (size_t i = 0; i < rangeCount; ++i)
    if (c >= ranges[i].first && c <= ranges[i].last) return glyphs[ranges[i].index + (c - ranges[i].first)];
  // The replacement character is the last glyph of the text fonts. Digits fall back to their last one too.
  const GlyphRange& last = ranges[rangeCount - 1];
  return glyphs[last.index + (last.last - last.first)];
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

void Canvas::clip(int x, int y, int w, int h, int fadeSides, int fadeTop, int fadeBottom) {
  x0_ = std::max(x, 0), y0_ = std::max(y, 0);
  x1_ = std::min(x + w, kWidth), y1_ = std::min(y + h, kHeight);
  fadeSides_ = fadeSides, fadeTop_ = fadeTop, fadeBottom_ = fadeBottom;
}

void Canvas::blend(int x, int y, uint16_t color, uint32_t alpha) {
  y += dy_;
  if (x < x0_ || x >= x1_ || y < y0_ || y >= y1_) return;
  if (fadeSides_) alpha = alpha * std::min({x - x0_ + 1, x1_ - x, fadeSides_}) / fadeSides_;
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

void Canvas::capsule(float x, float y, float w, float h, uint16_t color, uint8_t alpha) {
  const float r = std::min(w, h) / 2;
  for (int j = std::floor(y); j < std::ceil(y + h); ++j)
    for (int i = std::floor(x); i < std::ceil(x + w); ++i) {
      const float px = i + 0.5f, py = j + 0.5f;
      const float dx = px - std::clamp(px, x + r, x + w - r), dy = py - std::clamp(py, y + r, y + h - r);
      const float cover = std::clamp(r + 0.5f - std::sqrt(dx * dx + dy * dy), 0.0f, 1.0f);
      if (cover > 0) blend(i, j, color, static_cast<uint32_t>(cover * alpha));
    }
}

void Canvas::circle(float cx, float cy, float radius, uint16_t color, uint8_t alpha) {
  capsule(cx - radius, cy - radius, 2 * radius, 2 * radius, color, alpha);
}

void Canvas::arc(float cx, float cy, float radius, float thickness, float from, float to, uint16_t color, uint8_t alpha) {
  const float half = thickness / 2;
  for (int j = std::floor(cy - radius - 1); j <= cy + radius + 1; ++j)
    for (int i = std::floor(cx - radius - 1); i <= cx + radius + 1; ++i) {
      const float dx = i + 0.5f - cx, dy = j + 0.5f - cy;
      const float cover = std::clamp(half + 0.5f - std::fabs(std::sqrt(dx * dx + dy * dy) - radius + half), 0.0f, 1.0f);
      if (cover <= 0) continue;
      float turn = std::atan2(dx, -dy) / (2 * 3.14159265f);
      if (turn < 0) turn += 1;
      if (turn >= from && turn <= to) blend(i, j, color, static_cast<uint32_t>(cover * alpha));
    }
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
