// Vision One BLE protocol, see docs/protocol.md.
// Plain C++ with no Arduino dependency, so the same code runs in the host tests.
#pragma once

#include <cstddef>
#include <cstdint>
#include <functional>
#include <string>
#include <vector>

namespace vo {

constexpr uint8_t kProtocolVersion = 1;
constexpr size_t kMaxMessage = 1024;
constexpr size_t kFrameHeader = 2;

enum class Type : uint8_t {
  Hello = 0x01,
  Time = 0x02,
  Mode = 0x03,
  Display = 0x04,
  Microphone = 0x05,
  Motion = 0x06,
  LearnLook = 0x07,
  Caption = 0x10,
  Assistant = 0x11,
  Notification = 0x12,
  Music = 0x13,
  Timer = 0x14,
  Question = 0x15,
  StepsToday = 0x16,
  Navigation = 0x17,
  Update = 0x20,
  Info = 0x81,
  Status = 0x82,
  Wake = 0x83,
  UpdateStatus = 0x84,
  Gesture = 0x85,
  Steps = 0x86,
  Worn = 0x87,
  Look = 0x88,
};

enum class Mode : uint8_t { Clock = 0, Captions = 1, Assistant = 2, Music = 3 };

enum class AssistantState : uint8_t { Listening = 0, Thinking = 1, Append = 2, Done = 3, Error = 4 };

// What the motion sensor is used for.
enum MotionFlag : uint8_t {
  kMotionTap = 1 << 0,
  kMotionLook = 1 << 1,
  kMotionAnswer = 1 << 2,
  kMotionWorn = 1 << 3,
};

enum class Gesture : uint8_t { DoubleTap = 0, Yes = 1, No = 2 };

// How far the glasses are with learning what it means to look up.
enum class LookStep : uint8_t { Unknown = 0, Straight = 1, Up = 2, Known = 3, Failed = 4 };

enum Capability : uint16_t {
  kCapBattery = 1 << 0,
  kCapBacklight = 1 << 1,
  kCapMicrophone = 1 << 2,
  kCapMotion = 1 << 3,
  kCapUpdate = 1 << 4,
};

// Reads fields in order. After a read past the end, ok() is false and every value is zero or empty.
class Reader {
 public:
  Reader(const uint8_t* data, size_t size) : data_(data), size_(size) {}
  uint8_t u8();
  uint16_t u16();
  int16_t i16() { return static_cast<int16_t>(u16()); }
  uint32_t u32();
  std::string str8();
  std::string text();
  bool ok() const { return ok_; }

 private:
  bool take(size_t n);
  const uint8_t* data_;
  size_t size_;
  size_t pos_ = 0;
  bool ok_ = true;
};

class Writer {
 public:
  explicit Writer(Type type) { bytes_.push_back(static_cast<uint8_t>(type)); }
  Writer& u8(uint8_t v);
  Writer& u16(uint16_t v);
  Writer& u32(uint32_t v);
  Writer& str8(const std::string& v);
  Writer& text(const std::string& v);
  const std::vector<uint8_t>& bytes() const { return bytes_; }

 private:
  std::vector<uint8_t> bytes_;
};

// Turns frames back into messages.
class Assembler {
 public:
  // Returns true when `frame` completed a message, which is then in message().
  bool feed(const uint8_t* frame, size_t size);
  const std::vector<uint8_t>& message() const { return message_; }
  void reset();

 private:
  std::vector<uint8_t> message_;
  uint8_t next_ = 0;
  bool synced_ = false;     // next_ is meaningful
  bool assembling_ = false;
};

// Splits messages into frames.
class Framer {
 public:
  using Send = std::function<bool(const uint8_t*, size_t)>;
  // maxFrame is the ATT payload size (MTU - 3). Stops and returns false when send fails.
  bool send(const std::vector<uint8_t>& message, size_t maxFrame, const Send& send);
  void reset() { next_ = 0; }

 private:
  uint8_t next_ = 0;
};

// Longest prefix of `s` that fits in `max` bytes without cutting a character.
std::string utf8Prefix(const std::string& s, size_t max);

// Decodes the character at `pos` and moves past it. Invalid bytes give U+FFFD and move by one.
uint32_t utf8Next(const std::string& s, size_t& pos);

}  // namespace vo
