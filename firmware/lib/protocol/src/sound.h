// Sound from the microphone, packed to a quarter of its size with IMA ADPCM. That is good enough for speech recognition.
// A packet holds: u8 sequence number, i16 last sample, u8 step index, then two samples in every byte, the first in its low half.
// So each packet can be read without the ones before it.
#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>

namespace vo {

constexpr int kSoundRate = 16000;
constexpr size_t kSoundHeader = 4;

class SoundEncoder {
 public:
  std::vector<uint8_t> encode(const int16_t* samples, size_t count);  // an even count
  void reset() { *this = {}; }

 private:
  uint8_t next_ = 0;
  int last_ = 0, index_ = 0;
};

std::vector<int16_t> decodeSound(const std::vector<uint8_t>& packet);

}  // namespace vo
