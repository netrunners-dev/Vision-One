// Wiring and panel settings for each board.
#pragma once

#include <cstdint>

#define VO_FIRMWARE_VERSION "2.0.0-dev"

namespace config {

// The chips behind a 0.96" 80x160 panel.
enum class Controller : uint8_t { St7735, St7789 };

#if defined(VO_BOARD_S3)
// Seeed Studio 0.96" IPS Display with a XIAO ESP32-S3 Plus. All of this is on the board already.
constexpr uint8_t kBoardId = 2;
constexpr int kSclk = 7, kMosi = 9, kCs = 3, kDc = 4, kRst = 13, kBacklight = 12;
constexpr Controller kController = Controller::St7789;
constexpr uint32_t kPanelHz = 10000000;  // the most that this panel takes
constexpr int kPanelOffsetX = 0, kPanelOffsetY = 24;
constexpr bool kPanelInverted = false;
constexpr int kMicClock = 1, kMicData = 2;
constexpr int kSensorSda = 5, kSensorScl = 6;
constexpr int kBatteryPin = 10;
constexpr float kBatteryRatio = 2.975f;
#elif defined(VO_BOARD_C3)
// ESP32-C3 SuperMini with a separate display. GPIO 2, 8 and 9 decide how it starts, so they stay free.
constexpr uint8_t kBoardId = 1;
constexpr int kSclk = 4, kMosi = 6, kCs = 7, kDc = 10, kRst = 5, kBacklight = 3;
constexpr Controller kController = Controller::St7735;
constexpr uint32_t kPanelHz = 27000000;
// The 80x160 glass sits in the middle of the controller's 132x162 memory on most modules.
// If the picture is shifted, or its edge is noisy, change these two.
constexpr int kPanelOffsetX = 1, kPanelOffsetY = 26;
constexpr bool kPanelInverted = true;
constexpr int kSensorSda = -1, kSensorScl = -1;
// Battery level needs a divider from the cell to a pin from 0 to 4.
// Two equal resistors, for example 220k each, give a ratio of 2. Set the pin to turn the feature on.
constexpr int kBatteryPin = -1;
constexpr float kBatteryRatio = 2.0f;
#else
#error "Pick a board in platformio.ini"
#endif

constexpr bool kPanelBgr = true;

// How much louder the microphone gets. Lower it if loud voices sound broken.
constexpr float kMicGain = 6.0f;

}  // namespace config
