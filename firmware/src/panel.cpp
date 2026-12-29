#include "panel.h"

#include <Arduino.h>
#include <SPI.h>

#include <algorithm>

#include "config.h"

namespace {
constexpr uint8_t kMadY = 0x80, kMadX = 0x40, kMadV = 0x20, kMadBgr = 0x08;
constexpr uint8_t kSwReset = 0x01, kSleepIn = 0x10, kSleepOut = 0x11, kInvOff = 0x20, kInvOn = 0x21, kDisplayOn = 0x29,
                  kColumns = 0x2A, kRows = 0x2B, kWrite = 0x2C, kMadCtl = 0x36, kPixelFormat = 0x3A;
const SPISettings kSpi(config::kPanelHz, MSBFIRST, SPI_MODE0);
}  // namespace

void Panel::command(uint8_t cmd, const uint8_t* data, size_t size) {
  SPI.beginTransaction(kSpi);
  digitalWrite(config::kCs, LOW);
  digitalWrite(config::kDc, LOW);
  SPI.write(cmd);
  digitalWrite(config::kDc, HIGH);
  if (size) SPI.writeBytes(data, size);
  digitalWrite(config::kCs, HIGH);
  SPI.endTransaction();
}

void Panel::begin() {
  ledcAttach(config::kBacklight, 5000, 8);
  ledcWrite(config::kBacklight, 0);
  pinMode(config::kCs, OUTPUT);
  pinMode(config::kDc, OUTPUT);
  pinMode(config::kRst, OUTPUT);
  digitalWrite(config::kCs, HIGH);
  digitalWrite(config::kRst, LOW);
  delay(10);
  digitalWrite(config::kRst, HIGH);
  delay(120);
  SPI.begin(config::kSclk, -1, config::kMosi, -1);

  command(kSwReset);
  delay(150);
  command(kSleepOut);
  delay(120);
  const auto send = [this](uint8_t cmd, std::initializer_list<uint8_t> data) { command(cmd, data.begin(), data.size()); };
  if (config::kController == config::Controller::St7735) {
    send(kPixelFormat, {0x05});      // RGB565
    send(0xB1, {0x01, 0x2C, 0x2D});  // frame rate: normal, idle, partial
    send(0xB2, {0x01, 0x2C, 0x2D});
    send(0xB3, {0x01, 0x2C, 0x2D, 0x01, 0x2C, 0x2D});
    send(0xB4, {0x07});  // no line inversion
    send(0xC0, {0xA2, 0x02, 0x84});  // power
    send(0xC1, {0xC5});
    send(0xC2, {0x0A, 0x00});
    send(0xC3, {0x8A, 0x2A});
    send(0xC4, {0x8A, 0xEE});
    send(0xC5, {0x0E});
    send(0xE0, {0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D, 0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10});  // gamma
    send(0xE1, {0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D, 0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10});
  } else {
    // The values that Seeed uses for this panel.
    send(kPixelFormat, {0x55});  // RGB565
    send(0xB0, {0x00, 0xF0});    // the highest byte of a color comes first
    send(0xB2, {0x0C, 0x0C, 0x00, 0x33, 0x33});  // porch
    send(0xB7, {0x35});  // voltages
    send(0xBB, {0x19});
    send(0xC0, {0x2C});
    send(0xC2, {0x01});
    send(0xC3, {0x12});
    send(0xC4, {0x20});
    send(0xC6, {0x0F});  // 60 pictures per second
    send(0xD0, {0xA4, 0xA1});
    send(0xE0, {0xF0, 0x09, 0x13, 0x12, 0x12, 0x2B, 0x3C, 0x44, 0x4B, 0x1B, 0x18, 0x17, 0x1D, 0x21});  // gamma
    send(0xE1, {0xF0, 0x09, 0x13, 0x0C, 0x0D, 0x27, 0x3B, 0x44, 0x4D, 0x0B, 0x17, 0x17, 0x1D, 0x21});
  }
  command(config::kPanelInverted ? kInvOn : kInvOff);
  orient(false, false);
  command(kDisplayOn);
}

void Panel::orient(bool mirror, bool rotated) {
  // In landscape the controller's row order runs left to right, so MY mirrors the picture.
  uint8_t mad = kMadV | kMadX | (config::kPanelBgr ? kMadBgr : 0);
  if (rotated) mad ^= kMadX | kMadY;
  if (mirror) mad ^= kMadY;
  command(kMadCtl, &mad, 1);
  fresh_ = true;
}

void Panel::push(const vo::Canvas& canvas) {
  // Sends only the rows that changed, because a whole picture takes up to 20 ms.
  int top = 0, bottom = vo::kHeight - 1;
  const uint16_t *const now = canvas.data(), *const before = sent_.data();
  const auto same = [&](int y) { return std::equal(now + y * vo::kWidth, now + (y + 1) * vo::kWidth, before + y * vo::kWidth); };
  while (!fresh_ && top <= bottom && same(top)) ++top;
  while (!fresh_ && top <= bottom && same(bottom)) --bottom;
  if (top > bottom) return;
  sent_ = canvas, fresh_ = false;

  const auto window = [this](uint8_t cmd, int from, int to) {
    const uint8_t data[] = {uint8_t(from >> 8), uint8_t(from), uint8_t(to >> 8), uint8_t(to)};
    command(cmd, data, sizeof data);
  };
  window(kColumns, config::kPanelOffsetX, config::kPanelOffsetX + vo::kWidth - 1);
  window(kRows, config::kPanelOffsetY + top, config::kPanelOffsetY + bottom);
  SPI.beginTransaction(kSpi);
  digitalWrite(config::kCs, LOW);
  digitalWrite(config::kDc, LOW);
  SPI.write(kWrite);
  digitalWrite(config::kDc, HIGH);
  SPI.writePixels(now + top * vo::kWidth, (bottom - top + 1) * vo::kWidth * sizeof(uint16_t));
  digitalWrite(config::kCs, HIGH);
  SPI.endTransaction();
}

void Panel::backlight(uint8_t percent) {
  if (percent == backlight_) return;
  if (percent && asleep_) {
    command(kSleepOut);
    delay(120);
    asleep_ = false;
  }
  // Squared so that the steps look even.
  ledcWrite(config::kBacklight, percent ? max(1, percent * percent * 255 / 10000) : 0);
  if (!percent) {
    command(kSleepIn);
    delay(5);
    asleep_ = true;
  }
  backlight_ = percent;
}
