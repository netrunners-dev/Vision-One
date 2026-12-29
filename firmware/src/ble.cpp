#include "ble.h"

#include <Arduino.h>
#include <NimBLEDevice.h>

#include <atomic>
#include <deque>
#include <mutex>

#include "protocol.h"

namespace ble {

namespace {

constexpr char kService[] = "7a1e0001-5b0c-4f7e-9d3a-56495349304e";
constexpr char kRx[] = "7a1e0002-5b0c-4f7e-9d3a-56495349304e";
constexpr char kTx[] = "7a1e0003-5b0c-4f7e-9d3a-56495349304e";
constexpr char kSound[] = "7a1e0004-5b0c-4f7e-9d3a-56495349304e";
constexpr char kUpdate[] = "7a1e0005-5b0c-4f7e-9d3a-56495349304e";
constexpr size_t kMaxQueued = 32;
constexpr size_t kMaxPackets = 80;  // more than the phone sends ahead
constexpr uint32_t kPairingMs = 60000;

// BLE callbacks run in the NimBLE task. They only queue events for the main loop.
std::mutex mutex;
std::deque<Event> events;
std::deque<std::vector<uint8_t>> packets;
vo::Assembler assembler;  // NimBLE task only
vo::Framer framer;        // main loop only
NimBLECharacteristic* tx = nullptr;
NimBLECharacteristic* sound = nullptr;
std::atomic<uint16_t> connection{BLE_HS_CONN_HANDLE_NONE};
std::atomic<bool> trusted{false};
std::atomic<uint32_t> connectedAt{0};

void queue(Event event) {
  std::lock_guard<std::mutex> lock(mutex);
  if (event.kind == Event::Message && events.size() >= kMaxQueued) return;
  events.push_back(std::move(event));
}

class ServerCallbacks : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer* server, NimBLEConnInfo& info) override {
    assembler.reset();
    trusted = false;
    connectedAt = millis();
    connection = info.getConnHandle();
    hurry(false);
  }
  void onDisconnect(NimBLEServer*, NimBLEConnInfo&, int) override {
    connection = BLE_HS_CONN_HANDLE_NONE;
    queue({Event::Disconnected});
  }
  uint32_t onPassKeyDisplay() override {
    const uint32_t code = esp_random() % 1000000;
    queue({Event::Passkey, code});
    return code;
  }
  void onAuthenticationComplete(NimBLEConnInfo& info) override {
    queue({Event::PairingDone});
    if (info.isAuthenticated()) {
      trusted = true;
      queue({Event::Connected});
    } else {
      NimBLEDevice::getServer()->disconnect(info.getConnHandle());
    }
  }
};

class RxCallbacks : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* characteristic, NimBLEConnInfo&) override {
    const NimBLEAttValue value = characteristic->getValue();
    if (assembler.feed(value.data(), value.size())) queue({Event::Message, 0, assembler.message()});
  }
};

class UpdateCallbacks : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* characteristic, NimBLEConnInfo&) override {
    const NimBLEAttValue value = characteristic->getValue();
    std::lock_guard<std::mutex> lock(mutex);
    if (packets.size() < kMaxPackets) packets.emplace_back(value.data(), value.data() + value.size());
  }
};

size_t payload(uint16_t handle) {
  const size_t mtu = NimBLEDevice::getServer()->getPeerMTU(handle);
  return (mtu > 23 ? mtu : 23) - 3;
}

bool notify(NimBLECharacteristic* characteristic, const uint8_t* data, size_t size, uint16_t handle, int attempts) {
  while (!characteristic->notify(data, size, handle)) {
    if (--attempts <= 0) return false;
    delay(10);  // out of buffers, wait for the radio
  }
  return true;
}

}  // namespace

void begin() {
  NimBLEDevice::init("Vision One");
  NimBLEDevice::setMTU(247);
  NimBLEDevice::setSecurityAuth(true, true, true);
  NimBLEDevice::setSecurityIOCap(BLE_HS_IO_DISPLAY_ONLY);

  static ServerCallbacks serverCallbacks;
  static RxCallbacks rxCallbacks;
  static UpdateCallbacks updateCallbacks;
  NimBLEServer* server = NimBLEDevice::createServer();
  server->setCallbacks(&serverCallbacks, false);
  server->advertiseOnDisconnect(true);
  NimBLEService* service = server->createService(kService);
  service->createCharacteristic(kRx, NIMBLE_PROPERTY::WRITE | NIMBLE_PROPERTY::WRITE_ENC | NIMBLE_PROPERTY::WRITE_AUTHEN)
      ->setCallbacks(&rxCallbacks);
  service->createCharacteristic(kUpdate, NIMBLE_PROPERTY::WRITE_NR | NIMBLE_PROPERTY::WRITE_ENC | NIMBLE_PROPERTY::WRITE_AUTHEN)
      ->setCallbacks(&updateCallbacks);
  // Only used after an authenticated HELLO, so nothing is sent to a phone that has not paired.
  tx = service->createCharacteristic(kTx, NIMBLE_PROPERTY::NOTIFY);
  sound = service->createCharacteristic(kSound, NIMBLE_PROPERTY::NOTIFY);

  NimBLEAdvertising* advertising = NimBLEDevice::getAdvertising();
  advertising->addServiceUUID(kService);
  advertising->enableScanResponse(true);
  advertising->setName("Vision One");
  advertising->start();
}

bool poll(Event& event) {
  // Someone who connects but never pairs must not keep the owner out.
  const uint16_t handle = connection;
  if (handle != BLE_HS_CONN_HANDLE_NONE && !trusted && millis() - connectedAt > kPairingMs) {
    connectedAt = millis();
    NimBLEDevice::getServer()->disconnect(handle);
  }

  std::lock_guard<std::mutex> lock(mutex);
  if (events.empty()) return false;
  event = std::move(events.front());
  events.pop_front();
  if (event.kind == Event::Connected) framer.reset();
  return true;
}

bool send(const std::vector<uint8_t>& message) {
  const uint16_t handle = connection;
  if (handle == BLE_HS_CONN_HANDLE_NONE || !trusted) return false;
  return framer.send(message, payload(handle), [&](const uint8_t* data, size_t size) { return notify(tx, data, size, handle, 20); });
}

bool pollUpdate(std::vector<uint8_t>& packet) {
  std::lock_guard<std::mutex> lock(mutex);
  if (packets.empty()) return false;
  packet = std::move(packets.front());
  packets.pop_front();
  return true;
}

void hurry(bool on) {
  const uint16_t handle = connection;
  if (handle == BLE_HS_CONN_HANDLE_NONE) return;
  // Usually 30 to 50 ms, and the glasses may skip four turns when idle. Saves power and still feels instant.
  NimBLEDevice::getServer()->updateConnParams(handle, on ? 12 : 24, on ? 12 : 40, on ? 0 : 4, 400);
}

size_t packetSize() {
  const uint16_t handle = connection;
  return handle == BLE_HS_CONN_HANDLE_NONE ? 20 : payload(handle);
}

void sendSound(const std::vector<uint8_t>& packet) {
  const uint16_t handle = connection;
  // The microphone goes on meanwhile, so a radio that is stuck costs some sound and nothing more.
  if (handle != BLE_HS_CONN_HANDLE_NONE) notify(sound, packet.data(), packet.size(), handle, 5);
}

}  // namespace ble
