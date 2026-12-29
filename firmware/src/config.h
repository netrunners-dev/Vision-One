// Wiring and panel settings for each board.
#pragma once

#include <cstdint>

#define VO_FIRMWARE_VERSION "2.0.0-dev"

namespace config {

#if defined(VO_BOARD_C3)
// GPIO 2, 8 and 9 decide how the C3 starts, so they stay free.
constexpr uint8_t kBoardId = 1;
constexpr int kSclk = 4, kMosi = 6, kCs = 7, kDc = 10, kRst = 5, kBacklight = 3;
#elif defined(VO_BOARD_S3)
constexpr uint8_t kBoardId = 2;
constexpr int kSclk = 7, kMosi = 9, kCs = 3, kDc = 4, kRst = 5, kBacklight = 6;
#else
#error "Pick a board in platformio.ini"
#endif

// Battery level needs a divider from the cell to an ADC pin (GPIO 0 to 4 on the C3, 1 on the S3).
// Two equal resistors, for example 220k each, give a ratio of 2. Set the pin to turn the feature on.
constexpr int kBatteryPin = -1;
constexpr float kBatteryRatio = 2.0f;

// The 80x160 glass sits in the middle of the controller's 132x162 memory on most 0.96" modules.
// If the picture is shifted, or its edge is noisy, change these two.
constexpr int kPanelOffsetX = 1, kPanelOffsetY = 26;
constexpr bool kPanelBgr = true, kPanelInverted = true;
constexpr uint32_t kPanelHz = 27000000;

}  // namespace config
