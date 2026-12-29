#include "hearing.h"

#include <algorithm>
#include <cmath>
#include <cstring>

namespace vo {

namespace {

constexpr float kPi = 3.14159265f;
constexpr float kRate = 16000, kLowest = 125, kHighest = 7500;
constexpr float kFollow = 0.025f;  // how fast the level of a band follows, about 0.4 s

float mel(float hz) { return 1127 * std::log(1 + hz / 700); }
float hertz(float mel) { return 700 * (std::exp(mel / 1127) - 1); }

}  // namespace

Bands::Bands()
    : window_(kWindow), cos_(kFft / 2), sin_(kFft / 2), weight_(kFft / 2 + 1), sound_(kWindow), re_(kFft / 2), im_(kFft / 2), level_(kCount) {
  for (int i = 0; i < kWindow; ++i) window_[i] = (0.5f - 0.5f * std::cos(2 * kPi * (i + 0.5f) / kWindow)) / 32768;
  for (int i = 0; i < kFft / 2; ++i) cos_[i] = std::cos(2 * kPi * i / kFft), sin_[i] = std::sin(2 * kPi * i / kFft);
  // Bands overlap: each bin belongs to two neighbors, and the weight says how much of it goes to the upper one.
  const float low = mel(kLowest), step = (mel(kHighest) - low) / (kCount + 1);
  for (int band = 0; band <= kCount + 1; ++band) first_[band] = std::ceil(hertz(low + band * step) * kFft / kRate);
  for (int band = 0; band <= kCount; ++band)
    for (int bin = first_[band]; bin < first_[band + 1]; ++bin) weight_[bin] = (mel(bin * kRate / kFft) - low) / step - band;
}

void Bands::reset() {
  std::fill(sound_.begin(), sound_.end(), 0);
  fresh_ = true;
}

// A real transform of kFft values, done as a complex one of half the size.
void Bands::transform() {
  constexpr int n = kFft / 2;
  for (int i = 1, j = 0; i < n; ++i) {
    int bit = n >> 1;
    for (; j & bit; bit >>= 1) j ^= bit;
    j ^= bit;
    if (i < j) std::swap(re_[i], re_[j]), std::swap(im_[i], im_[j]);
  }
  for (int size = 2; size <= n; size *= 2) {
    const int half = size / 2, turn = kFft / size;
    for (int k = 0; k < half; ++k) {
      const float c = cos_[k * turn], s = sin_[k * turn];
      for (int a = k; a < n; a += size) {
        const int b = a + half;
        const float x = re_[b] * c + im_[b] * s, y = im_[b] * c - re_[b] * s;
        re_[b] = re_[a] - x, im_[b] = im_[a] - y;
        re_[a] += x, im_[a] += y;
      }
    }
  }
}

void Bands::next(const int16_t* samples, float* out) {
  std::copy(sound_.begin() + kHop, sound_.end(), sound_.begin());
  std::copy(samples, samples + kHop, sound_.end() - kHop);
  std::fill(re_.begin(), re_.end(), 0), std::fill(im_.begin(), im_.end(), 0);
  for (int i = 0; i < kWindow; ++i) (i % 2 ? im_ : re_)[i / 2] = sound_[i] * window_[i];
  transform();

  float energy[kCount + 2] = {};  // one more at each end, for what falls outside
  constexpr int n = kFft / 2;
  for (int band = 0; band <= kCount; ++band)
    for (int bin = first_[band]; bin < first_[band + 1]; ++bin) {
      // Takes the two halves apart again.
      const int k = bin % n, m = (n - k) % n;
      const float er = re_[k] + re_[m], ei = im_[k] - im_[m], or_ = im_[k] + im_[m], oi = re_[m] - re_[k];
      const float c = cos_[k], s = sin_[k];
      const float x = er + or_ * c + oi * s, y = ei + oi * c - or_ * s;
      const float power = (x * x + y * y) / 4;
      energy[band + 1] += power * weight_[bin];
      energy[band] += power * (1 - weight_[bin]);
    }

  for (int band = 0; band < kCount; ++band) {
    const float now = energy[band + 1];
    level_[band] = fresh_ ? now : level_[band] + kFollow * (now - level_[band]);
    out[band] = std::sqrt(now * std::exp(-0.98f * std::log(level_[band] + 1e-6f)) + 2) - 1.41421356f;
  }
  fresh_ = false;
}

WakeWord::WakeWord(const uint8_t* model) {
  // The file: how many blocks, the width, the length of the first layer, the limit, the lengths of the blocks, and
  // then for each layer the scales, the biases and the weights. Everything starts at a multiple of 4 bytes.
  const int32_t* const head = reinterpret_cast<const int32_t*>(model);
  const int count = head[0];
  width_ = head[1], first_ = head[2];
  std::memcpy(&limit_, &head[3], sizeof limit_);
  const uint8_t* at = model + (4 + count) * 4;
  const auto layer = [&](int outputs, int weights) {
    Layer l;
    l.scale = reinterpret_cast<const float*>(at), at += outputs * 4;
    l.bias = reinterpret_cast<const float*>(at), at += outputs * 4;
    l.weights = reinterpret_cast<const int8_t*>(at), at += (weights + 3) / 4 * 4;
    return l;
  };
  entry_ = layer(width_, width_ * first_ * Bands::kCount);
  blocks_.resize(count);
  for (int i = 0; i < count; ++i) {
    Block& b = blocks_[i];
    b.length = head[4 + i];
    b.deep = layer(width_, width_ * b.length);
    b.wide = layer(width_, width_ * width_);
    b.past.resize(width_ * b.length);
  }
  exit_ = layer(1, width_);
  hops_.resize(first_ * Bands::kCount), x_.resize(width_), y_.resize(width_);
}

void WakeWord::reset() {
  bands_.reset();
  std::fill(hops_.begin(), hops_.end(), 0);
  for (Block& b : blocks_) std::fill(b.past.begin(), b.past.end(), 0);
  std::fill(recent_, recent_ + 3, 0), chance_ = 0, rest_ = almost_ = 0;
}

float WakeWord::score(const float* bands) {
  const auto all = [](const Layer& l, int out, const float* in, int count) {
    const int8_t* const w = l.weights + out * count;
    float sum = 0;
    for (int i = 0; i < count; ++i) sum += in[i] * w[i];
    return sum * l.scale[out] + l.bias[out];
  };
  const int size = first_ * Bands::kCount, fresh = kStep * Bands::kCount;
  std::copy(hops_.begin() + fresh, hops_.end(), hops_.begin());
  std::copy(bands, bands + fresh, hops_.end() - fresh);
  for (int o = 0; o < width_; ++o) x_[o] = std::max(0.0f, all(entry_, o, hops_.data(), size));

  for (Block& b : blocks_) {
    std::copy(x_.begin(), x_.end(), b.past.begin() + b.at * width_);
    b.at = (b.at + 1) % b.length;  // now the oldest one
    std::fill(y_.begin(), y_.end(), 0);
    for (int i = 0; i < b.length; ++i) {
      const float* const in = &b.past[(b.at + i) % b.length * width_];
      const int8_t* const w = b.deep.weights + i * width_;
      for (int c = 0; c < width_; ++c) y_[c] += in[c] * w[c];
    }
    for (int c = 0; c < width_; ++c) y_[c] *= b.deep.scale[c];
    for (int o = 0; o < width_; ++o) x_[o] += std::max(0.0f, all(b.wide, o, y_.data(), width_));
  }
  return all(exit_, 0, x_.data(), width_);
}

bool WakeWord::heard(const int16_t* samples) {
  float numbers[kStep * Bands::kCount];
  for (int i = 0; i < kStep; ++i) bands_.next(samples + i * Bands::kHop, numbers + i * Bands::kCount);
  recent_[0] = recent_[1], recent_[1] = recent_[2];
  recent_[2] = 1 / (1 + std::exp(-score(numbers)));
  chance_ = (recent_[0] + recent_[1] + recent_[2]) / 3;
  if (rest_ > 0) return --rest_, false;
  // Who is not heard says it again. The second time, half a second to four seconds later, it may be less clear.
  const float near = 0.6f * limit_;
  if (almost_) ++almost_;
  if (chance_ >= limit_ || (almost_ > 16 && chance_ >= near)) {
    rest_ = 50;  // 1.5 s, so that one word counts once
    almost_ = 0;
    return true;
  }
  if (chance_ >= near) almost_ = 1;
  if (almost_ > 133) almost_ = 0;
  return false;
}

}  // namespace vo
