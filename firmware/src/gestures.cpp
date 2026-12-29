#include "gestures.h"

#include <Arduino.h>
#include <Preferences.h>
#include <Wire.h>

#include <atomic>
#include <deque>
#include <mutex>

#include "config.h"

// The sensor is an LSM6DS3TR-C. It finds double taps and counts steps by itself, the rest is up to vo::Motion.
namespace gestures {

namespace {

constexpr uint8_t kAddress = 0x6A, kWhoAmI = 0x0F, kChip = 0x6A, kControl = 0x12, kTapSource = 0x1C, kStepCount = 0x4B;
constexpr float kShakeUnit = 0.061e-3f, kTurnUnit = 17.5e-3f;  // g and degrees per second
constexpr uint8_t kSettings[][2] = {
    {kControl, 0x44},  // both bytes of a number belong together, and registers follow each other
    {0x10, 0x60},      // acceleration up to 2 g, 416 times a second for the taps
    {0x17, 0x88},      // smoothed below 8 Hz, because it is read 50 times a second
    {0x11, 0x34},      // turning up to 500 degrees per second, 52 times a second
    {0x19, 0x14},      // counts steps
    {0x58, 0x8F},      // taps from every side, kept until they are read
    {0x59, 0x0C},      // a tap has at least 0.75 g
    {0x5A, 0x7F},      // the second one comes within half a second
    {0x5B, 0x80},      // reports two, not one
};
constexpr char kSpace[] = "gestures", kLook[] = "look";

bool found = false;
std::atomic<uint32_t> walked{0};
std::mutex mutex;  // for the two below
vo::Motion motion;
std::deque<Event> events;

bool write(uint8_t address, uint8_t value) {
  Wire.beginTransmission(kAddress);
  Wire.write(address);
  Wire.write(value);
  return Wire.endTransmission() == 0;
}

bool read(uint8_t address, uint8_t* data, size_t size) {
  Wire.beginTransmission(kAddress);
  Wire.write(address);
  return Wire.endTransmission(false) == 0 && Wire.requestFrom(kAddress, size) == size && Wire.readBytes(data, size) == size;
}

bool start() {
  if (config::kSensorSda < 0 || !Wire.begin(config::kSensorSda, config::kSensorScl, 400000)) return false;
  uint8_t chip = 0;
  if (!read(kWhoAmI, &chip, 1) || chip != kChip) return false;
  write(kControl, 0x01);  // it may still have settings from before a restart
  delay(20);
  for (const auto& [address, value] : kSettings)
    if (!write(address, value)) return false;
  return true;
}

void countSteps() {
  static int last = -1;  // the sensor may have counted before the glasses started again
  uint8_t data[2];
  if (!read(kStepCount, data, sizeof data)) return;
  const uint16_t now = data[0] | data[1] << 8;
  if (last >= 0) walked += static_cast<uint16_t>(now - last);
  last = now;
}

void run(void*) {
  TickType_t at = xTaskGetTickCount();
  for (int round = 0;; ++round) {
    vTaskDelayUntil(&at, pdMS_TO_TICKS(1000 / vo::Motion::kRate));
    if (round % vo::Motion::kRate == 0) countSteps();
    uint8_t data[18];  // the taps are first, the turning starts at 6 and the acceleration at 12
    if (!read(kTapSource, data, sizeof data)) continue;
    const auto vec = [&](int start, float unit) {
      const auto part = [&](int i) { return static_cast<int16_t>(data[start + i] | data[start + i + 1] << 8) * unit; };
      return vo::Vec{part(0), part(2), part(4)};
    };
    std::lock_guard<std::mutex> lock(mutex);
    const Event event = motion.next(vec(12, kShakeUnit), vec(6, kTurnUnit), data[0] & 0x10);
    if (event != Event::None) events.push_back(event);
  }
}

}  // namespace

void begin() {
  if (!(found = start())) return;
  vo::Vec look[2];
  Preferences saved;
  if (saved.begin(kSpace, true) && saved.getBytes(kLook, look, sizeof look) == sizeof look) motion.setLook(look[0], look[1]);
  saved.end();
  xTaskCreate(run, "gestures", 4096, nullptr, 3, nullptr);
}

bool available() { return found; }

Event poll() {
  std::lock_guard<std::mutex> lock(mutex);
  if (events.empty()) return Event::None;
  const Event event = events.front();
  events.pop_front();
  return event;
}

void askedNow() {
  std::lock_guard<std::mutex> lock(mutex);
  motion.askedNow();
}

void learnLook(bool on) {
  std::lock_guard<std::mutex> lock(mutex);
  on ? motion.learnLook() : motion.stopLearning();
}

void keepLook() {
  vo::Vec look[2];
  {
    std::lock_guard<std::mutex> lock(mutex);
    look[0] = motion.straight(), look[1] = motion.up();
  }
  Preferences saved;
  if (saved.begin(kSpace)) saved.putBytes(kLook, look, sizeof look);
  saved.end();
}

vo::LookStep lookStep() {
  std::lock_guard<std::mutex> lock(mutex);
  return motion.lookStep();
}

float lookProgress() {
  std::lock_guard<std::mutex> lock(mutex);
  return motion.lookProgress();
}

uint32_t steps() { return walked; }

}  // namespace gestures
