// The BLE side of the protocol: one phone, paired with a code shown on the glasses.
#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>

namespace ble {

struct Event {
  enum Kind : uint8_t { Connected, Disconnected, Passkey, PairingDone, Message } kind;
  uint32_t passkey = 0;
  std::vector<uint8_t> message;
};

void begin();

// These are for the main loop only.
bool poll(Event& event);
bool send(const std::vector<uint8_t>& message);
bool pollUpdate(std::vector<uint8_t>& packet);  // pieces of a new program
void hurry(bool on);                            // answers faster, but takes more power

// These are for the microphone's task.
size_t packetSize();
void sendSound(const std::vector<uint8_t>& packet);

}  // namespace ble
