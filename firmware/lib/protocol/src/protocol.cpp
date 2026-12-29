#include "protocol.h"

#include <algorithm>

namespace vo {

namespace {
constexpr uint8_t kFirst = 1 << 0;
constexpr uint8_t kLast = 1 << 1;
}  // namespace

bool Reader::take(size_t n) {
  if (!ok_ || size_ - pos_ < n) {
    ok_ = false;
    return false;
  }
  pos_ += n;
  return true;
}

uint8_t Reader::u8() { return take(1) ? data_[pos_ - 1] : 0; }

uint16_t Reader::u16() {
  if (!take(2)) return 0;
  return static_cast<uint16_t>(data_[pos_ - 2] | (data_[pos_ - 1] << 8));
}

uint32_t Reader::u32() {
  if (!take(4)) return 0;
  const uint8_t* p = data_ + pos_ - 4;
  return static_cast<uint32_t>(p[0]) | static_cast<uint32_t>(p[1]) << 8 | static_cast<uint32_t>(p[2]) << 16 |
         static_cast<uint32_t>(p[3]) << 24;
}

std::string Reader::str8() {
  const size_t n = u8();
  if (!take(n)) return {};
  return std::string(reinterpret_cast<const char*>(data_ + pos_ - n), n);
}

std::string Reader::text() {
  if (!ok_) return {};
  const size_t n = size_ - pos_;
  pos_ = size_;
  return std::string(reinterpret_cast<const char*>(data_ + pos_ - n), n);
}

Writer& Writer::u8(uint8_t v) {
  bytes_.push_back(v);
  return *this;
}

Writer& Writer::u16(uint16_t v) { return u8(v & 0xff).u8(v >> 8); }

Writer& Writer::u32(uint32_t v) { return u16(v & 0xffff).u16(v >> 16); }

Writer& Writer::str8(const std::string& v) {
  const std::string cut = utf8Prefix(v, 255);
  u8(static_cast<uint8_t>(cut.size()));
  bytes_.insert(bytes_.end(), cut.begin(), cut.end());
  return *this;
}

Writer& Writer::text(const std::string& v) {
  const std::string cut = utf8Prefix(v, kMaxMessage - std::min(kMaxMessage, bytes_.size()));
  bytes_.insert(bytes_.end(), cut.begin(), cut.end());
  return *this;
}

void Assembler::reset() {
  message_.clear();
  synced_ = false;
  assembling_ = false;
}

bool Assembler::feed(const uint8_t* frame, size_t size) {
  if (size < kFrameHeader) {
    assembling_ = false;
    return false;
  }
  const uint8_t flags = frame[0];
  const uint8_t seq = frame[1];
  const bool inOrder = synced_ && seq == next_;
  synced_ = true;
  next_ = static_cast<uint8_t>(seq + 1);

  if (flags & kFirst) {
    message_.clear();
    assembling_ = true;
  } else if (!inOrder) {
    assembling_ = false;
  }
  if (!assembling_) return false;

  const size_t payload = size - kFrameHeader;
  if (message_.size() + payload > kMaxMessage) {
    assembling_ = false;
    return false;
  }
  message_.insert(message_.end(), frame + kFrameHeader, frame + size);
  if (!(flags & kLast)) return false;
  assembling_ = false;
  return !message_.empty();
}

bool Framer::send(const std::vector<uint8_t>& message, size_t maxFrame, const Send& send) {
  if (message.empty() || message.size() > kMaxMessage || maxFrame <= kFrameHeader) return false;
  const size_t slice = maxFrame - kFrameHeader;
  std::vector<uint8_t> frame;
  for (size_t at = 0; at < message.size(); at += slice) {
    const size_t n = std::min(slice, message.size() - at);
    const uint8_t flags = (at == 0 ? kFirst : 0) | (at + n == message.size() ? kLast : 0);
    frame.assign({flags, next_++});
    frame.insert(frame.end(), message.begin() + at, message.begin() + at + n);
    if (!send(frame.data(), frame.size())) return false;
  }
  return true;
}

std::string utf8Prefix(const std::string& s, size_t max) {
  if (s.size() <= max) return s;
  size_t end = max;
  while (end > 0 && (static_cast<uint8_t>(s[end]) & 0xC0) == 0x80) --end;
  return s.substr(0, end);
}

uint32_t utf8Next(const std::string& s, size_t& pos) {
  const auto at = [&](size_t i) { return static_cast<uint8_t>(s[i]); };
  const uint8_t lead = at(pos);
  size_t extra = 0;
  uint32_t cp = lead;
  uint32_t min = 0;
  if (lead >= 0xF0 && lead < 0xF8) {
    extra = 3, cp = lead & 0x07, min = 0x10000;
  } else if (lead >= 0xE0 && lead < 0xF0) {
    extra = 2, cp = lead & 0x0F, min = 0x800;
  } else if (lead >= 0xC0 && lead < 0xE0) {
    extra = 1, cp = lead & 0x1F, min = 0x80;
  } else if (lead >= 0x80) {
    ++pos;
    return 0xFFFD;
  }
  if (pos + extra >= s.size()) {
    ++pos;
    return 0xFFFD;
  }
  for (size_t i = 1; i <= extra; ++i) {
    if ((at(pos + i) & 0xC0) != 0x80) {
      ++pos;
      return 0xFFFD;
    }
    cp = cp << 6 | (at(pos + i) & 0x3F);
  }
  if (cp < min || cp > 0x10FFFF || (cp >= 0xD800 && cp < 0xE000)) {
    ++pos;
    return 0xFFFD;
  }
  pos += extra + 1;
  return cp;
}

}  // namespace vo
