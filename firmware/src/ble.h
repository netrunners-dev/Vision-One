// The BLE side of the protocol: one phone, paired with a code shown on the glasses.
#pragma once

#include <cstdint>
#include <vector>

namespace ble {

struct Event {
  enum Kind : uint8_t { Connected, Disconnected, Passkey, PairingDone, Message } kind;
  uint32_t passkey = 0;
  std::vector<uint8_t> message;
};

void begin();
bool poll(Event& event);  // called from the main loop
bool send(const std::vector<uint8_t>& message);

}  // namespace ble
