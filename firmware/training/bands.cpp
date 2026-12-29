// Lets the training use the same code as the glasses.
#include <algorithm>
#include <cmath>

#include "hearing.h"

#ifdef _WIN32
#define OUT extern "C" __declspec(dllexport)
#else
#define OUT extern "C"
#endif

OUT void bands(const int16_t* samples, int hops, uint8_t* out) {
  vo::Bands bands;
  float values[vo::Bands::kCount];
  for (int i = 0; i < hops; ++i) {
    bands.next(samples + i * vo::Bands::kHop, values);
    for (float v : values) *out++ = std::min(255.0f, std::round(v * 40));
  }
}

// Says after which steps of 30 ms the word was heard. Also gives the chance after each step.
OUT int heard(const uint8_t* model, const int16_t* samples, int steps, float* chance, int* where, int most) {
  vo::WakeWord word(model);
  int count = 0;
  for (int i = 0; i < steps; ++i) {
    if (word.heard(samples + i * vo::WakeWord::kSamples) && count < most) where[count++] = i;
    chance[i] = word.chance();
  }
  return count;
}
