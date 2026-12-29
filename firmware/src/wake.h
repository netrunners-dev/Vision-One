// Finds a wake word in sound, on the chip itself. Only for boards with PSRAM.
#pragma once

#include <cstdint>
#include <string>

namespace wake {

std::string words();                // the words that are in this firmware, one on each line
bool listenFor(uint8_t word);       // an index into words(), false when the model does not load
size_t chunk();                     // how many samples heard() takes
bool heard(int16_t* samples);

}  // namespace wake
