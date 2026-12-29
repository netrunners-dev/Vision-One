#include "motion.h"

#include <algorithm>
#include <cmath>

namespace vo {

namespace {

constexpr float kDt = 1.0f / Motion::kRate, kRadians = 3.14159265f / 180;

Vec operator+(const Vec& a, const Vec& b) { return {a.x + b.x, a.y + b.y, a.z + b.z}; }
Vec operator-(const Vec& a, const Vec& b) { return {a.x - b.x, a.y - b.y, a.z - b.z}; }
Vec operator*(const Vec& a, float f) { return {a.x * f, a.y * f, a.z * f}; }
float dot(const Vec& a, const Vec& b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
Vec cross(const Vec& a, const Vec& b) { return {a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x}; }
float length(const Vec& a) { return std::sqrt(dot(a, a)); }
Vec unit(const Vec& a) { return a * (1 / std::max(length(a), 1e-6f)); }
float angle(const Vec& a, const Vec& b) { return std::atan2(length(cross(a, b)), dot(a, b)); }

constexpr int seconds(float s) { return static_cast<int>(s * Motion::kRate); }

// On a table the numbers only have the noise of the sensor. A head is never that calm, its pulse alone is more.
constexpr float kStillShake = 0.005f, kStillTurn = 0.4f;
constexpr int kStillSeconds = 20;
constexpr float kPickedUpShake = 0.03f, kPickedUpTurn = 3;
constexpr int kSettle = seconds(1.5f);  // hands knock on the glasses while they put them on

constexpr float kLeastLook = 10 * kRadians, kMostLook = 30 * kRadians;
constexpr int kLearnDelay = seconds(3), kLearnHold = seconds(1), kLearnLimit = seconds(20);

}  // namespace

Motion::Event Motion::next(const Vec& a, const Vec& w, bool tapped) {
  if (!started_) gravity_ = a, started_ = true;
  // Follows the turning at once, and the acceleration slowly, because steps and nods shake that one.
  gravity_ = gravity_ + cross(gravity_, w * kRadians) * kDt;
  gravity_ = gravity_ + (a - gravity_) * (std::fabs(length(a) - 1) < 0.2f ? 0.02f : 0.002f);

  const Event change = wear(a, w);
  if (change != Event::None || !worn_) {
    nods_ = noes_ = {}, settled_ = 0;
    return change;
  }
  learn(w);
  if (settled_ < kSettle) ++settled_;
  else if (tapped) return Event::DoubleTap;

  const Vec up = unit(gravity_);
  const float around = dot(w, up);     // shaking the head
  const Vec flat = w - up * around;    // nodding, or bending it to a side
  if (!knows_ && length(flat) > 12) ears_ = unit(ears_ * 0.7f + flat * ((dot(flat, ears_) < 0 ? -0.3f : 0.3f) / length(flat)));
  const float nod = dot(w, ears_);
  if (rest_ > 0) {  // however long somebody goes on nodding, it counts once
    rest_ = length(w) > 20 ? seconds(0.5f) : rest_ - 1;
  } else {
    const bool yes = nods_.next(nod, around), no = noes_.next(around, length(flat));
    if (yes || no) {
      nods_ = noes_ = {}, rest_ = seconds(0.5f);
      return yes ? Event::Yes : Event::No;
    }
  }
  return looksUp() ? Event::LookUp : Event::None;
}

// Three quick turns, each the other way than the one before it.
bool Motion::Swings::next(float speed, float across) {
  constexpr float kSlow = 12, kFast = 30, kLeast = 3.5f;  // degrees per second, and degrees
  const float fast = std::fabs(speed);
  const int now = fast < kSlow ? 0 : speed > 0 ? 1 : -1;
  if (now != sign) sign = now, length = 0, angle = peak = 0, counted = false;
  if (count) own += speed * speed, other += across * across;
  if (!now) {
    if (++pause > seconds(0.45f)) *this = {};
    return false;
  }
  pause = 0, angle += fast * kDt, peak = std::max(peak, fast);
  if (++length > seconds(0.7f)) return *this = {}, sign = now, length = seconds(0.7f), counted = true, false;  // looks around
  if (counted || angle < kLeast || peak < kFast) return false;
  counted = true;
  count = last == -sign ? count + 1 : 1;
  last = sign;
  if (count == 1) own = other = 0;
  return count >= 3 && own > 2.5f * other;
}

void Motion::Block::add(const Vec& v) {
  if (!size++) low = high = v;
  low = {std::min(low.x, v.x), std::min(low.y, v.y), std::min(low.z, v.z)};
  high = {std::max(high.x, v.x), std::max(high.y, v.y), std::max(high.z, v.z)};
}

float Motion::Block::range() const { return std::max({high.x - low.x, high.y - low.y, high.z - low.z}); }

Motion::Event Motion::wear(const Vec& a, const Vec& w) {
  if (!worn_) {
    if (length(a - restShake_) < kPickedUpShake && length(w - restTurn_) < kPickedUpTurn) return Event::None;
    worn_ = true, calm_ = 0, shakes_ = turns_ = {};
    return Event::PutOn;
  }
  shakes_.add(a), turns_.add(w);
  if (shakes_.size < kRate) return Event::None;
  const bool still = shakes_.range() < kStillShake && turns_.range() < kStillTurn;
  restShake_ = (shakes_.low + shakes_.high) * 0.5f, restTurn_ = (turns_.low + turns_.high) * 0.5f;
  shakes_ = turns_ = {};
  calm_ = still ? calm_ + 1 : std::max(0, calm_ - 3);  // somebody may bump into the table
  if (calm_ < kStillSeconds) return Event::None;
  worn_ = false;
  stopLearning();
  return Event::TakenOff;
}

void Motion::setLook(const Vec& straight, const Vec& up) {
  straight_ = unit(straight), high_ = unit(up);
  ears_ = unit(cross(straight_, high_));
  limit_ = std::clamp(0.6f * angle(straight_, high_), kLeastLook, kMostLook);
  knows_ = true, above_ = 0;
}

bool Motion::looksUp() {
  if (!knows_) return false;
  const float along = dot(gravity_, straight_), across = dot(gravity_, cross(ears_, straight_));
  if (along * along + across * across < 0.25f) return false;  // lies on a side
  const float now = std::atan2(across, along);
  if (now < limit_ / 2) above_ = 0;
  // Only the moment counts, so that the screen can go off while somebody goes on looking up.
  return now > limit_ && above_ <= seconds(0.15f) && ++above_ > seconds(0.15f);
}

void Motion::learnLook() { step_ = LookStep::Straight, waited_ = held_ = 0, sum_ = {}; }

void Motion::stopLearning() {
  if (step_ == LookStep::Straight || step_ == LookStep::Up) step_ = LookStep::Failed;
}

float Motion::lookProgress() const {
  if (step_ == LookStep::Straight) return std::min(1.0f, static_cast<float>(std::min(waited_, kLearnDelay) + held_) / (kLearnDelay + kLearnHold));
  return step_ == LookStep::Up ? static_cast<float>(held_) / kLearnHold : 0;
}

void Motion::learn(const Vec& turning) {
  if (step_ != LookStep::Straight && step_ != LookStep::Up) return;
  if (++waited_ > kLearnLimit) return stopLearning();
  const Vec now = unit(gravity_);
  // First there has to be time to look away from the phone.
  const bool ready = step_ == LookStep::Straight ? waited_ > kLearnDelay : angle(first_, now) > 12 * kRadians;
  if (!ready || length(turning) > 12) {
    held_ = 0, sum_ = {};
    return;
  }
  sum_ = sum_ + now;
  if (++held_ < kLearnHold) return;
  waited_ = held_ = 0;
  if (step_ == LookStep::Straight) {
    first_ = unit(sum_), sum_ = {}, step_ = LookStep::Up;
  } else {
    setLook(first_, sum_);
    above_ = seconds(0.15f) + 1;  // they are looking up right now
    step_ = LookStep::Unknown;  // done, from now on it is known
  }
}

}  // namespace vo
