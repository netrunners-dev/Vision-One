// The microphone. The sound stays on the glasses until the wake word was heard, or until the phone asks for it.
#pragma once

#include <cstdint>
#include <string>

namespace voice {

enum : uint8_t { kSend = 1, kWake = 2 };  // the flags of a MICROPHONE message

enum class Event : uint8_t { None, Heard, NoAnswer };

void begin();
bool available();               // false when the board has no microphone
std::string wakeWords();        // one on each line
void set(uint8_t flags, uint8_t word);
Event poll();

}  // namespace voice
