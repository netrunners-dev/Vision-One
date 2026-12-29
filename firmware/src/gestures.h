// The motion sensor of the glasses, and what the head does with it.
#pragma once

#include <cstdint>

#include "motion.h"

namespace gestures {

using Event = vo::Motion::Event;

void begin();
bool available();      // false when the board has no sensor
Event poll();          // what happened since the last time, in order
void askedNow();       // forgets half a nod
void learnLook(bool on);
void keepLook();       // saves what was learned
vo::LookStep lookStep();
float lookProgress();
uint32_t steps();      // since the start

}  // namespace gestures
