// Finds out what the head does, from the numbers of a motion sensor. It does not matter how the sensor is turned in its case.
// Plain C++ with no Arduino dependency, so the same code runs in the host tests.
#pragma once

#include <cstdint>

#include "protocol.h"

namespace vo {

struct Vec {
  float x = 0, y = 0, z = 0;
};

class Motion {
 public:
  static constexpr int kRate = 50;  // samples per second

  enum class Event : uint8_t { None, DoubleTap, LookUp, Yes, No, TakenOff, PutOn };

  // The acceleration in g and the turning in degrees per second. The sensor finds a double tap by itself.
  Event next(const Vec& acceleration, const Vec& turning, bool tapped = false);
  bool worn() const { return worn_; }
  void askedNow() { nods_ = noes_ = {}; }  // only what comes after a question is an answer

  // To notice that the wearer looks up, it has to see once how they look straight ahead and how they look up.
  void learnLook();
  void stopLearning();
  LookStep lookStep() const { return step_ != LookStep::Unknown ? step_ : knows_ ? LookStep::Known : LookStep::Unknown; }
  float lookProgress() const;
  bool knowsLook() const { return knows_; }
  void setLook(const Vec& straight, const Vec& up);
  const Vec& straight() const { return straight_; }
  const Vec& up() const { return high_; }

 private:
  // Counts turns to and fro around one axis.
  struct Swings {
    int sign = 0, last = 0, length = 0, pause = 0, count = 0;
    bool counted = false;
    float angle = 0, peak = 0, own = 0, other = 0;
    bool next(float speed, float across);
  };
  // The range of the numbers within a second.
  struct Block {
    Vec low, high;
    int size = 0;
    void add(const Vec& v);
    float range() const;
  };

  Event wear(const Vec& acceleration, const Vec& turning);
  bool looksUp();
  void learn(const Vec& turning);

  bool started_ = false;
  Vec gravity_;  // where up is, from the sensor's view

  bool worn_ = true;
  Block shakes_, turns_;
  Vec restShake_, restTurn_;
  int calm_ = 0;     // seconds without any movement
  int settled_ = 0;  // samples since they were put on

  Vec ears_{1, 0, 0};  // the axis of a nod goes through the ears
  Swings nods_, noes_;
  int rest_ = 0;

  bool knows_ = false;
  Vec straight_, high_;
  float limit_ = 0;  // how far up is up, in radians
  int above_ = 0;
  LookStep step_ = LookStep::Unknown;
  int waited_ = 0, held_ = 0;
  Vec sum_, first_;
};

}  // namespace vo
