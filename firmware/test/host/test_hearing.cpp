// Host test for "Hey, Vision". Run with firmware/test/host/run.sh.
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iterator>
#include <string>
#include <vector>

#include "hearing.h"

static std::vector<uint8_t> read(const std::string& path) {
  std::ifstream in(path, std::ios::binary);
  return {std::istreambuf_iterator<char>(in), {}};
}

// test_hearing <model> <recording> <how often the word is in it> ...
int main(int argc, char** argv) {
  const std::vector<uint8_t> model = read(argv[1]);
  int failures = 0;
  for (int i = 2; i + 1 < argc; i += 2) {
    const std::vector<uint8_t> file = read(argv[i]);  // 16 kHz mono 16-bit, with the usual header of 44 bytes
    const int expected = std::stoi(argv[i + 1]);
    std::vector<int16_t> sound(file.size() < 44 ? 0 : (file.size() - 44) / 2);
    if (!sound.empty()) std::memcpy(sound.data(), file.data() + 44, sound.size() * 2);
    vo::WakeWord word(model.data());
    int heard = 0;
    for (size_t at = 0; at + vo::WakeWord::kSamples <= sound.size(); at += vo::WakeWord::kSamples)
      if (word.heard(&sound[at])) ++heard, std::printf("  heard at %.2f s\n", (at + vo::WakeWord::kSamples) / 16000.0);
    if (sound.empty() || heard != expected) std::printf("FAIL %s: %d instead of %d\n", argv[i], heard, expected), ++failures;
  }
  if (failures) return 1;
  std::printf("The wake word is heard when it should be\n");
}
