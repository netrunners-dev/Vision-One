// Host tests for the gestures, with a made-up head that wears the sensor turned in many ways. Run with firmware/test/host/run.sh.
#include <cmath>
#include <cstdio>
#include <functional>
#include <random>
#include <utility>

#include "motion.h"

using vo::LookStep;
using vo::Motion;
using vo::Vec;
using Event = Motion::Event;

static int failures = 0;
#define CHECK(cond)                                              \
  do {                                                           \
    if (!(cond)) {                                               \
      std::printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #cond); \
      ++failures;                                                \
    }                                                            \
  } while (0)

constexpr float kPi = 3.14159265f, kDt = 1.0f / Motion::kRate;

static std::mt19937 random_{7};
static float noise(float size) { return std::normal_distribution<float>(0, size)(random_); }

struct Counts {
  int taps = 0, lookUp = 0, yes = 0, no = 0, off = 0, on = 0;
  float offAt = 0;
};

// Wears the sensor. The angles are in degrees: pitch looks up, yaw to a side.
struct Head {
  Motion motion;
  float pitch = 0, yaw = 0, pulse = 1, time = 0;
  bool tapped = false;  // with the next sample
  Vec x, y, z, bias;  // how the sensor sits on the head, and what it says when nothing turns

  explicit Head(bool known = true) {
    // Three axes at right angles, turned at random.
    const float a = std::uniform_real_distribution<float>(0, 2 * kPi)(random_), b = std::uniform_real_distribution<float>(0, 2 * kPi)(random_);
    const float c = std::uniform_real_distribution<float>(-1, 1)(random_), s = std::sqrt(1 - c * c);
    z = {s * std::cos(a), s * std::sin(a), c};
    const Vec side = {-std::sin(a), std::cos(a), 0}, other = {z.y * side.z - z.z * side.y, z.z * side.x - z.x * side.z, z.x * side.y - z.y * side.x};
    x = {side.x * std::cos(b) + other.x * std::sin(b), side.y * std::cos(b) + other.y * std::sin(b), side.z * std::cos(b) + other.z * std::sin(b)};
    y = {z.y * x.z - z.z * x.y, z.z * x.x - z.x * x.z, z.x * x.y - z.y * x.x};
    bias = {noise(1.5f), noise(1.5f), noise(1.5f)};
    if (known) motion.setLook(sensor(gravity(0)), sensor(gravity(25)));
  }

  Vec sensor(const Vec& v) const { return {x.x * v.x + y.x * v.y + z.x * v.z, x.y * v.x + y.y * v.y + z.y * v.z, x.z * v.x + y.z * v.y + z.z * v.z}; }
  // Where up is for a head that looks up by an angle: x goes through the ears, y up, z forward.
  static Vec gravity(float degrees) { return {0, std::cos(degrees * kPi / 180), std::sin(degrees * kPi / 180)}; }

  // Moves for some seconds. The angles start where they are, `bounce` is the acceleration of walking.
  Counts move(float seconds, const std::function<float(float)>& up, const std::function<float(float)>& side = nullptr, float bounce = 0) {
    Counts counts;
    const float pitch0 = pitch, yaw0 = yaw;
    for (int i = 1; i <= seconds * Motion::kRate; ++i) {
      const float t = i * kDt, beforePitch = pitch, beforeYaw = yaw;
      time += kDt;
      pitch = pitch0 + (up ? up(t) : 0), yaw = yaw0 + (side ? side(t) : 0);
      const Vec g = gravity(pitch);
      const float lift = 1 + bounce * std::sin(2 * kPi * 1.9f * time);
      const float turnUp = (pitch - beforePitch) / kDt, turnSide = (yaw - beforeYaw) / kDt;
      // The pulse and the small sway of a head that holds still.
      const float sway = pulse * (0.5f * std::sin(2 * kPi * 0.31f * time) + 0.35f * std::sin(2 * kPi * 1.15f * time));
      Vec w = sensor({-turnUp + sway, g.y * turnSide + sway * 0.6f, g.z * turnSide + sway * 0.3f});
      Vec a = sensor({g.x, g.y * lift, g.z * lift});
      a = {a.x + noise(0.0004f), a.y + noise(0.0004f), a.z + noise(0.0004f)};
      w = {w.x + bias.x + noise(0.03f), w.y + bias.y + noise(0.03f), w.z + bias.z + noise(0.03f)};
      switch (motion.next(a, w, std::exchange(tapped, false))) {
        case Event::DoubleTap: ++counts.taps; break;
        case Event::LookUp: ++counts.lookUp; break;
        case Event::Yes: ++counts.yes; break;
        case Event::No: ++counts.no; break;
        case Event::TakenOff: ++counts.off, counts.offAt = t; break;
        case Event::PutOn: ++counts.on; break;
        case Event::None: break;
      }
    }
    return counts;
  }
  Counts rest(float seconds) { return move(seconds, nullptr); }
};

static auto swing(float degrees, float hz, float turns) {
  return [=](float t) { return t < turns / hz ? degrees * std::sin(2 * kPi * hz * t) : 0; };
}
// Goes to an angle within some seconds and stays there.
static auto go(float degrees, float within) {
  return [=](float t) { return t < within ? degrees * (0.5f - 0.5f * std::cos(kPi * t / within)) : degrees; };
}
static bool nothing(const Counts& c) { return !c.taps && !c.lookUp && !c.yes && !c.no && !c.off && !c.on; }

static void yesAndNo() {
  for (int i = 0; i < 60; ++i) {
    Head head(i % 2);  // also before it knows how the wearer looks up
    CHECK(nothing(head.rest(3)));
    const float size = 5 + i % 4 * 3, hz = 1.4f + i % 3 * 0.5f;
    Counts c = head.move(3, swing(-size, hz, 2));
    CHECK(c.yes == 1 && c.no == 0 && c.lookUp == 0);
    c = head.move(3, nullptr, swing(size * 1.5f, hz, 2));
    CHECK(c.no == 1 && c.yes == 0 && c.lookUp == 0);
    c = head.move(6, swing(-size, hz, 6));  // very sure of it
    CHECK(c.yes == 1 && c.no == 0);
  }
}

static void nothingElse() {
  for (int i = 0; i < 30; ++i) {
    Head head(i % 3);
    head.rest(2);
    CHECK(nothing(head.move(2, go(-40, 0.8f))));               // looks down at the phone
    CHECK(nothing(head.move(2, go(40, 0.9f))));                // and straight again
    CHECK(nothing(head.move(2, nullptr, go(70, 0.6f))));       // looks to a side
    CHECK(nothing(head.move(3, nullptr, go(-140, 1.2f))));     // and to the other
    CHECK(nothing(head.move(3, nullptr, go(70, 0.8f))));
    CHECK(nothing(head.move(1.5f, swing(-9, 1.6f, 0.5f))));    // a single small bow
    CHECK(nothing(head.move(60, swing(1.6f, 1.9f, 1000), swing(1.8f, 0.95f, 1000), 0.25f)));  // walks for a minute
  }
}

static void looksUp() {
  for (int i = 0; i < 30; ++i) {
    Head head;
    head.rest(1);
    CHECK(head.move(4, go(25, 0.5f)).lookUp == 1);  // once, no matter how long
    CHECK(nothing(head.move(30, swing(3, 0.2f, 100))));
    CHECK(nothing(head.move(2, go(-25, 0.5f))));
    CHECK(head.move(2, go(25, 0.7f)).lookUp == 1);  // and again
    CHECK(nothing(head.move(2, go(-25, 0.5f))));
    CHECK(nothing(head.move(2, go(7, 0.5f))));      // a little is not enough
    Head stranger(false);
    CHECK(nothing(stranger.move(4, go(30, 0.6f))));  // it was never told what up is
  }
}

static void learns() {
  for (int i = 0; i < 30; ++i) {
    Head head(false);
    head.move(1, go(-35, 0.5f));  // looks at the phone when it starts
    head.motion.learnLook();
    CHECK(head.motion.lookStep() == LookStep::Straight);
    head.move(2, go(35, 1));
    CHECK(head.motion.lookStep() == LookStep::Straight && head.motion.lookProgress() < 0.6f);
    head.rest(2.5f);
    CHECK(head.motion.lookStep() == LookStep::Up);
    head.rest(2);
    CHECK(head.motion.lookStep() == LookStep::Up && !head.motion.knowsLook());  // waits for them
    CHECK(nothing(head.move(2.5f, go(22, 0.6f))));
    CHECK(head.motion.lookStep() == LookStep::Known && head.motion.knowsLook());
    CHECK(nothing(head.move(2, go(-22, 0.6f))));
    CHECK(head.move(2, go(22, 0.6f)).lookUp == 1);
    // It can be saved and given back.
    Head next(false);
    next.x = head.x, next.y = head.y, next.z = head.z;
    next.motion.setLook(head.motion.straight(), head.motion.up());
    next.rest(1);
    CHECK(next.move(2, go(22, 0.6f)).lookUp == 1);
    // Without anybody who looks up it gives up, and keeps what it knew.
    next.motion.learnLook();
    next.move(3, go(-22, 0.6f)), next.rest(30);
    CHECK(next.motion.lookStep() == LookStep::Failed && next.motion.knowsLook());
  }
}

static void takenOff() {
  for (int i = 0; i < 20; ++i) {
    Head head(i % 2);
    head.pulse = i % 2 ? 1 : 0.6f;
    CHECK(nothing(head.rest(900)));  // a quarter of an hour in an armchair
    head.pulse = 0;                  // on the table
    Counts c = head.rest(60);
    CHECK(c.off == 1 && c.on == 0 && c.offAt > 19 && c.offAt < 23 && !head.motion.worn());
    CHECK(nothing(head.rest(600)));
    c = head.move(1, go(-30, 0.8f));  // picked up
    CHECK(c.on == 1 && !c.yes && !c.no && !c.lookUp && head.motion.worn());
  }
}

static void taps() {
  Head head;
  const auto tap = [&] { return head.tapped = true, head.rest(0.5f).taps; };
  head.rest(2);
  CHECK(tap() == 1 && tap() == 1 && nothing(head.rest(5)));
  head.pulse = 0;
  CHECK(head.rest(30).off == 1);
  CHECK(tap() == 0);                                 // somebody knocks on the table
  head.pulse = 1, head.tapped = true;
  const Counts c = head.move(1, go(-30, 0.8f));      // or puts them on
  CHECK(c.on == 1 && c.taps == 0);
  head.rest(1);
  CHECK(tap() == 1);
}

// Half a nod before a question does not count.
static void asked() {
  Head head;
  head.rest(2);
  CHECK(nothing(head.move(0.4f, swing(-8, 1.9f, 0.5f))));
  head.motion.askedNow();
  CHECK(nothing(head.move(2, swing(-8, 1.9f, 0.5f))));
  CHECK(head.move(2, swing(-8, 1.9f, 2)).yes == 1);
  // Somebody who still shakes their head has not seen the next question yet.
  CHECK(head.move(1.2f, nullptr, swing(12, 1.9f, 20)).no == 1);
  head.motion.askedNow();
  CHECK(nothing(head.move(2, nullptr, swing(12, 1.9f, 2.5f))));
  CHECK(head.move(3, nullptr, swing(12, 1.9f, 2)).no == 1);
}

int main() {
  yesAndNo();
  nothingElse();
  looksUp();
  learns();
  takenOff();
  taps();
  asked();
  std::puts(failures ? "FAILED" : "The gestures are what they should be");
  return failures ? 1 : 0;
}
