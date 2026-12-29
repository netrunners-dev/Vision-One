#include "sound.h"

#include <algorithm>

namespace vo {

namespace {

constexpr int kSteps[] = {7,     8,     9,     10,    11,    12,    13,    14,    16,    17,    19,   21,    23,    25,    28,
                          31,    34,    37,    41,    45,    50,    55,    60,    66,    73,    80,   88,    97,    107,   118,
                          130,   143,   157,   173,   190,   209,   230,   253,   279,   307,   337,  371,   408,   449,   494,
                          544,   598,   658,   724,   796,   876,   963,   1060,  1166,  1282,  1411, 1552,  1707,  1878,  2066,
                          2272,  2499,  2749,  3024,  3327,  3660,  4026,  4428,  4871,  5358,  5894, 6484,  7132,  7845,  8630,
                          9493,  10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767};
constexpr int kMaxIndex = sizeof kSteps / sizeof *kSteps - 1;
constexpr int kNextIndex[] = {-1, -1, -1, -1, 2, 4, 6, 8};

// Both sides do this with every code, so that they stay together.
void follow(int code, int& last, int& index) {
  const int step = kSteps[index];
  const int change = (step >> 3) + (code & 4 ? step : 0) + (code & 2 ? step >> 1 : 0) + (code & 1 ? step >> 2 : 0);
  last = std::clamp(code & 8 ? last - change : last + change, -32768, 32767);
  index = std::clamp(index + kNextIndex[code & 7], 0, kMaxIndex);
}

int closest(int sample, int last, int index) {
  int code = sample < last ? 8 : 0, left = sample < last ? last - sample : sample - last;
  for (int bit = 4, step = kSteps[index]; bit; bit >>= 1, step >>= 1)
    if (left >= step) code |= bit, left -= step;
  return code;
}

}  // namespace

std::vector<uint8_t> SoundEncoder::encode(const int16_t* samples, size_t count) {
  std::vector<uint8_t> packet = {next_++, static_cast<uint8_t>(last_ & 0xff), static_cast<uint8_t>(last_ >> 8 & 0xff), static_cast<uint8_t>(index_)};
  packet.reserve(kSoundHeader + count / 2);
  for (size_t i = 0; i + 1 < count; i += 2) {
    const int low = closest(samples[i], last_, index_);
    follow(low, last_, index_);
    const int high = closest(samples[i + 1], last_, index_);
    follow(high, last_, index_);
    packet.push_back(static_cast<uint8_t>(low | high << 4));
  }
  return packet;
}

std::vector<int16_t> decodeSound(const std::vector<uint8_t>& packet) {
  std::vector<int16_t> samples;
  if (packet.size() < kSoundHeader || packet[3] > kMaxIndex) return samples;
  int last = static_cast<int16_t>(packet[1] | packet[2] << 8), index = packet[3];
  for (size_t i = kSoundHeader; i < packet.size(); ++i)
    for (const int code : {packet[i] & 15, packet[i] >> 4}) {
      follow(code, last, index);
      samples.push_back(static_cast<int16_t>(last));
    }
  return samples;
}

}  // namespace vo
