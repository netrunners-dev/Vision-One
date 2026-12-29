#include <Arduino.h>

#include "config.h"
#include "ble.h"
#include "panel.h"
#include "ui.h"

namespace {

vo::Ui ui;
vo::Canvas canvas;
Panel panel;
bool mirror = false, rotated = false;
int battery = -1;

struct Reading {
  int percent = -1;
  uint16_t millivolts = 0;
};

Reading readBattery() {
  if (config::kBatteryPin < 0) return {};
  uint32_t sum = 0;
  for (int i = 0; i < 16; ++i) sum += analogReadMilliVolts(config::kBatteryPin);
  const float mv = sum / 16.0f * config::kBatteryRatio;
  // Resting voltage of a lithium cell from empty to full, in steps of 10 percent.
  static const uint16_t kCurve[] = {3300, 3600, 3690, 3730, 3770, 3800, 3850, 3920, 4000, 4080, 4180};
  int percent = 100;
  for (int i = 0; i < 10; ++i)
    if (mv < kCurve[i + 1]) {
      percent = mv <= kCurve[i] ? i * 10 : int(i * 10 + (mv - kCurve[i]) * 10 / (kCurve[i + 1] - kCurve[i]));
      break;
    }
  return {percent, uint16_t(mv)};
}

void sendStatus(const Reading& r) {
  ble::send(vo::Writer(vo::Type::Status).u8(r.percent < 0 ? 255 : r.percent).u16(r.millivolts).bytes());
}

void sendInfo() {
  uint16_t capabilities = vo::kCapBacklight;
  if (config::kBatteryPin >= 0) capabilities |= vo::kCapBattery;
  ble::send(vo::Writer(vo::Type::Info)
                 .u8(vo::kProtocolVersion)
                 .u8(config::kBoardId)
                 .u8(vo::kWidth)
                 .u8(vo::kHeight)
                 .u16(capabilities)
                 .str8(VO_FIRMWARE_VERSION)
                 .bytes());
}

void handle(const ble::Event& event, uint32_t now) {
  switch (event.kind) {
    case ble::Event::Connected: ui.setConnected(true, now); break;
    case ble::Event::Disconnected: ui.setConnected(false, now); break;
    case ble::Event::Passkey: ui.setPasskey(event.passkey, now); break;
    case ble::Event::PairingDone: ui.setPasskey(-1, now); break;
    case ble::Event::Message:
      if (event.message[0] == static_cast<uint8_t>(vo::Type::Hello)) {
        sendInfo();
        sendStatus(readBattery());
      } else {
        ui.onMessage(event.message, now);
      }
      break;
  }
}

}  // namespace

void setup() {
  Serial.begin(115200);
  setCpuFrequencyMhz(80);  // the lowest speed the radio works at
  panel.begin();
  ble::begin();
  Serial.println("Vision One " VO_FIRMWARE_VERSION);
}

void loop() {
  static uint32_t batteryAt = 0;
  const uint32_t now = millis();

  ble::Event event;
  while (ble::poll(event)) handle(event, now);

  if (config::kBatteryPin >= 0 && (battery < 0 || now - batteryAt >= 30000)) {
    batteryAt = now;
    const Reading reading = readBattery();
    if (reading.percent != battery) {
      battery = reading.percent;
      ui.setBattery(battery);
      sendStatus(reading);
    }
  }

  if (ui.mirror() != mirror || ui.rotated() != rotated) {
    mirror = ui.mirror(), rotated = ui.rotated();
    panel.orient(mirror, rotated);
    panel.push(canvas);
  }
  if (ui.render(canvas, now)) panel.push(canvas);
  panel.backlight(ui.screenOn(now) ? ui.brightness() : 0);
  delay(5);
}
