// Driver for the 0.96" 160x80 panel.
#pragma once

#include "canvas.h"

class Panel {
 public:
  void begin();
  void orient(bool mirror, bool rotated);
  void push(const vo::Canvas& canvas);
  void backlight(uint8_t percent);  // 0 also puts the panel to sleep

 private:
  void command(uint8_t cmd, const uint8_t* data = nullptr, size_t size = 0);
  vo::Canvas sent_;
  bool fresh_ = true;  // nothing of sent_ is on the panel
  uint8_t backlight_ = 0;
  bool asleep_ = false;
};
