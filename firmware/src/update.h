// Takes a new program from the phone. It goes next to the running one, and only takes over once it is complete and intact.
// If it then does not reach the phone, the next start goes back to the program before it.
#pragma once

#include <cstdint>
#include <vector>

namespace update {

enum class State : uint8_t { Receiving = 0, Done = 1, Failed = 2 };  // as in an UPDATE_STATUS message

State begin(uint32_t size);
// A packet is a u32 offset and a piece of the program. Returns true when the phone should hear about the progress.
bool write(const std::vector<uint8_t>& packet);
void cancel();

bool active();
State state();
uint32_t received();
int percent();

void keepThisProgram();
uint32_t buildId();

}  // namespace update
