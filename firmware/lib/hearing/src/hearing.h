// Finds a wake word in sound. Plain C++, so that the glasses, the tests and the training all run the same code.
#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>

namespace vo {

// Turns every 10 ms of 16 kHz sound into 40 numbers: how loud each band is, compared to how loud it has just been.
class Bands {
 public:
  static constexpr int kCount = 40, kHop = 160;

  Bands();
  void reset();
  void next(const int16_t* samples, float* out);  // takes kHop samples, gives kCount numbers

 private:
  static constexpr int kWindow = 480, kFft = 512;

  void transform();

  std::vector<float> window_, cos_, sin_, weight_;
  std::vector<int16_t> sound_;
  std::vector<float> re_, im_, level_;
  int first_[kCount + 2] = {};
  bool fresh_ = true;
};

// A small network that looks at the last two seconds, 33 times per second. The model is a file made by the training.
class WakeWord {
 public:
  static constexpr int kStep = 3;                       // hops
  static constexpr int kSamples = kStep * Bands::kHop;  // what heard() takes, 30 ms

  explicit WakeWord(const uint8_t* model);
  void reset();
  bool heard(const int16_t* samples);  // true once, right after the word
  float chance() const { return chance_; }
  float score(const float* bands);     // takes kStep hops of numbers, for the tests

 private:
  // Weights of 8 bits, with one scale for each output.
  struct Layer {
    const float* scale;
    const float* bias;
    const int8_t* weights;
  };
  struct Block {
    int length;
    Layer deep, wide;
    std::vector<float> past;  // the last inputs, as a ring
    int at = 0;
  };

  Bands bands_;
  int width_ = 0, first_ = 0;
  Layer entry_{}, exit_{};
  std::vector<Block> blocks_;
  std::vector<float> hops_, x_, y_;
  float limit_ = 1, recent_[3] = {}, chance_ = 0;
  int rest_ = 0, almost_ = 0;  // steps left to wait, and since the last time it was nearly heard
};

}  // namespace vo
