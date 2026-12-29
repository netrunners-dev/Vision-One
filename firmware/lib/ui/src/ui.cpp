#include "ui.h"

#include <algorithm>
#include <cstdio>

namespace vo {

namespace {

constexpr uint16_t kWhite = rgb(255, 255, 255), kGrey = rgb(150, 150, 150), kDim = rgb(60, 60, 60);
constexpr uint16_t kRed = rgb(239, 63, 64);

constexpr uint32_t kHoldMs = 2500;         // before long text starts to scroll
constexpr uint32_t kRowMs = 1400;          // time to scroll one row
constexpr uint32_t kFrameMs = 50;          // while something moves
constexpr uint32_t kTimerDoneMs = 8000;
constexpr size_t kMaxCaptionLines = 6;
constexpr size_t kMaxAnswer = 4096;

bool reached(uint32_t now, uint32_t when) { return static_cast<int32_t>(now - when) >= 0; }

std::u32string ascii(const char* s) { return std::u32string(s, s + std::char_traits<char>::length(s)); }

std::u32string clockText(uint32_t seconds) {
  char out[16];
  if (seconds >= 3600)
    std::snprintf(out, sizeof out, "%u:%02u:%02u", unsigned(seconds / 3600), unsigned(seconds / 60 % 60), unsigned(seconds % 60));
  else
    std::snprintf(out, sizeof out, "%u:%02u", unsigned(seconds / 60), unsigned(seconds % 60));
  return ascii(out);
}

// Day and month for a day count since 1970-01-01.
void civil(uint32_t days, unsigned& day, unsigned& month) {
  const uint32_t z = days + 719468, doe = z % 146097;
  const uint32_t yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
  const uint32_t doy = doe - (365 * yoe + yoe / 4 - yoe / 100), mp = (5 * doy + 2) / 153;
  day = doy - (153 * mp + 2) / 5 + 1;
  month = mp < 10 ? mp + 3 : mp - 9;
}

std::u32string fit(const std::u32string& s, size_t columns) {
  return s.size() <= columns ? s : s.substr(0, columns - 1) + U"…";
}

}  // namespace

std::u32string displayText(const std::string& utf8) {
  std::u32string out;
  for (size_t pos = 0; pos < utf8.size();) {
    char32_t c = utf8Next(utf8, pos);
    if (c == '\n' || c == '\r' || c == '\t' || c == 0xA0) c = ' ';
    const bool hidden = c < 0x20 || c == 0x7F || (c >= 0x200B && c <= 0x200F) || (c >= 0xFE00 && c <= 0xFE0F) ||
                        (c >= 0x2600 && c <= 0x27BF) || c >= 0x1F000;
    if (hidden || (c == ' ' && (out.empty() || out.back() == ' '))) continue;
    out.push_back(c);
  }
  while (!out.empty() && out.back() == ' ') out.pop_back();
  return out;
}

std::vector<std::u32string> wrap(const std::u32string& text, size_t columns) {
  std::vector<std::u32string> rows;
  size_t at = 0;
  while (at < text.size()) {
    if (text[at] == ' ') {
      ++at;
      continue;
    }
    size_t end = std::min(at + columns, text.size());
    if (end < text.size() && text[end] != ' ') {
      const size_t space = text.rfind(' ', end);
      if (space != std::u32string::npos && space > at) end = space;
    }
    size_t last = end;
    while (last > at && text[last - 1] == ' ') --last;
    rows.push_back(text.substr(at, last - at));
    at = end;
  }
  return rows;
}

void Ui::Scroller::restart(uint32_t now) {
  rows.clear();
  offset = 0;
  last = now;
  holdUntil = now + kHoldMs;
}

void Ui::touch(uint32_t now) {
  lastActivity_ = now;
  dirty_ = true;
}

void Ui::redrawIn(uint32_t now, uint32_t ms) {
  if (reached(nextDraw_, now + ms)) nextDraw_ = now + ms;
}

void Ui::setConnected(bool connected, uint32_t now) {
  connected_ = connected;
  passkey_ = -1;
  if (!connected) {
    mode_ = Mode::Clock;
    captions_.clear();
    answer_.clear();
    answerView_.restart(now);
    notifying_ = false;
  }
  touch(now);
}

void Ui::setPasskey(int32_t code, uint32_t now) {
  passkey_ = code;
  touch(now);
}

void Ui::setBattery(int percent) {
  if (percent != battery_) dirty_ = true;
  battery_ = percent;
}

bool Ui::screenOn(uint32_t now) const {
  return screenOff_ == 0 || passkey_ >= 0 || notifying_ || timerDone_ || now - lastActivity_ < screenOff_ * 1000u;
}

void Ui::onMessage(const std::vector<uint8_t>& message, uint32_t now) {
  if (message.empty()) return;
  Reader r(message.data() + 1, message.size() - 1);
  switch (static_cast<Type>(message[0])) {
    case Type::Time: {
      const uint32_t utc = r.u32();
      const int16_t offset = r.i16();
      const bool h24 = r.u8() != 0;
      if (!r.ok()) return;
      timeBase_ = utc, timeAt_ = now, utcOffset_ = offset * 60, clock24_ = h24, hasTime_ = true;
      dirty_ = true;
      return;
    }
    case Type::Mode: {
      const uint8_t mode = r.u8();
      if (!r.ok() || mode > static_cast<uint8_t>(Mode::Music)) return;
      if (static_cast<Mode>(mode) != mode_) {
        captions_.clear();
        answer_.clear();
        answerView_.restart(now);
        assistant_ = AssistantState::Listening;
      }
      mode_ = static_cast<Mode>(mode);
      return touch(now);
    }
    case Type::Display: {
      const uint8_t brightness = r.u8(), off = r.u8(), flags = r.u8();
      if (!r.ok()) return;
      brightness_ = std::min<uint8_t>(brightness, 100), screenOff_ = off;
      mirror_ = flags & 1, rotated_ = flags & 2;
      return touch(now);
    }
    case Type::Caption: {
      const uint16_t id = r.u16();
      const uint8_t flags = r.u8();
      const std::u32string text = displayText(r.text());
      if (!r.ok()) return;
      auto it = std::find_if(captions_.begin(), captions_.end(), [&](const Line& l) { return l.id == id; });
      if (it == captions_.end()) {
        captions_.push_back({id, false, false, {}});
        if (captions_.size() > kMaxCaptionLines) captions_.pop_front();
        it = captions_.end() - 1;
      }
      it->final = flags & 1, it->translated = flags & 2, it->text = text;
      return touch(now);
    }
    case Type::Assistant: {
      const uint8_t state = r.u8();
      const std::string text = r.text();
      if (!r.ok() || state > static_cast<uint8_t>(AssistantState::Error)) return;
      assistant_ = static_cast<AssistantState>(state);
      if (assistant_ == AssistantState::Append || assistant_ == AssistantState::Error) {
        if (assistant_ == AssistantState::Error) answer_.clear();
        if (answer_.empty()) answerView_.restart(now);
        answer_ += utf8Prefix(text, kMaxAnswer - std::min(kMaxAnswer, answer_.size()));
        answerView_.rows = wrap(displayText(answer_), kWidth / kLarge.width);
      } else if (assistant_ != AssistantState::Done) {
        answer_.clear();
        answerView_.restart(now);
      }
      return touch(now);
    }
    case Type::Notification: {
      const uint8_t seconds = r.u8();
      const std::string app = r.str8(), title = r.str8(), body = r.text();
      if (!r.ok()) return;
      notifyApp_ = displayText(app), notifyTitle_ = displayText(title);
      notifyView_.restart(now);
      notifyView_.rows = wrap(displayText(body), kWidth / kSmall.width);
      // Long texts stay until they have scrolled through.
      const int hiddenRows = static_cast<int>(notifyView_.rows.size()) - 4;
      const uint32_t scroll = hiddenRows > 0 ? 2 * kHoldMs + hiddenRows * kRowMs : 0;
      notifyUntil_ = now + std::max<uint32_t>(seconds * 1000u, scroll);
      notifying_ = true;
      return touch(now);
    }
    case Type::Music: {
      const bool playing = r.u8() != 0;
      const uint16_t position = r.u16(), duration = r.u16();
      const std::string artist = r.str8(), title = r.text();
      if (!r.ok()) return;
      playing_ = playing, position_ = position, duration_ = duration, musicAt_ = now;
      artist_ = displayText(artist), title_ = displayText(title);
      if (mode_ == Mode::Music) touch(now);
      return;
    }
    case Type::Timer: {
      const uint32_t seconds = r.u32();
      const std::string label = r.text();
      if (!r.ok()) return;
      timing_ = seconds > 0 && seconds < 7 * 86400u;
      timerDone_ = false;
      timerEnd_ = now + seconds * 1000u;
      timerLabel_ = displayText(label);
      return touch(now);
    }
    default:
      return;
  }
}

bool Ui::render(Canvas& c, uint32_t now) {
  if (notifying_ && reached(now, notifyUntil_)) notifying_ = false, touch(now);
  if (timing_ && reached(now, timerEnd_)) timing_ = false, timerDone_ = true, touch(now);
  if (timerDone_ && reached(now, timerEnd_ + kTimerDoneMs)) timerDone_ = false, touch(now);
  // Keeps the clock right when the millisecond counter wraps after 49 days.
  if (hasTime_ && now - timeAt_ >= 3600000u) timeBase_ += 3600, timeAt_ += 3600000u;

  if (!dirty_ && !reached(now, nextDraw_)) return false;
  dirty_ = false;
  nextDraw_ = now + 60000;

  c.clear();
  if (passkey_ >= 0) {
    char code[8];
    std::snprintf(code, sizeof code, "%06u", unsigned(passkey_ % 1000000));
    c.centered(kSmall, 8, U"Pairing code", kGrey);
    c.centered(kLarge, 30, ascii(code), kRed, 2);
    return true;
  }
  if (timerDone_) {
    const bool on = (now - timerEnd_) / 400 % 2 == 0;
    c.centered(kSmall, 10, fit(timerLabel_, 26), kGrey);
    c.centered(kLarge, 34, U"Time's up", on ? kRed : kDim);
    redrawIn(now, 100);
    return true;
  }
  if (notifying_) {
    drawNotification(c, now);
    return true;
  }
  switch (mode_) {
    case Mode::Clock: drawClock(c, now); break;
    case Mode::Captions: drawCaptions(c); break;
    case Mode::Assistant: drawAssistant(c, now); break;
    case Mode::Music: drawMusic(c, now); break;
  }
  if (timing_) drawTimerBadge(c, now);
  return true;
}

void Ui::drawScroller(Canvas& c, Scroller& s, const Font& f, int top, uint16_t color, uint32_t now) {
  const int hidden = static_cast<int>(s.rows.size()) * f.height - (kHeight - top);
  // The step is capped so that text never jumps after a pause in drawing.
  if (hidden > 0 && reached(now, s.holdUntil))
    s.offset = std::min<float>(hidden, s.offset + float(std::min(now - s.last, 2 * kFrameMs)) * f.height / kRowMs);
  s.last = now;
  if (s.offset < hidden) redrawIn(now, reached(now, s.holdUntil) ? kFrameMs : s.holdUntil - now);
  int y = top - static_cast<int>(s.offset);
  for (const auto& row : s.rows) {
    if (y + f.height > top) c.text(f, 0, y, row, color);
    y += f.height;
  }
}

void Ui::drawClock(Canvas& c, uint32_t now) {
  if (hasTime_) {
    const uint32_t local = unixNow(now) + utcOffset_;
    unsigned hour = local / 3600 % 24, day, month;
    if (!clock24_) hour = hour % 12 ? hour % 12 : 12;
    char out[12];
    std::snprintf(out, sizeof out, "%02u:%02u", hour, unsigned(local / 60 % 60));
    c.centered(kLarge, 4, ascii(out), kWhite, 3);
    civil(local / 86400, day, month);
    std::snprintf(out, sizeof out, "%u.%u.", day, month);
    c.text(kSmall, 4, 66, ascii(out), kGrey);
    redrawIn(now, 60000 - (local % 60 * 1000 + (now - timeAt_) % 1000));
  } else {
    c.centered(kLarge, 24, U"Vision One", kWhite);
  }
  if (!connected_) c.centered(kSmall, 66, U"No phone", kRed);
  if (battery_ >= 0) {
    char out[8];
    std::snprintf(out, sizeof out, "%d%%", std::min(battery_, 100));
    const std::u32string text = ascii(out);
    c.text(kSmall, kWidth - 4 - static_cast<int>(text.size()) * kSmall.width, 66, text, battery_ <= 15 ? kRed : kGrey);
  }
}

void Ui::drawCaptions(Canvas& c) {
  struct Row {
    std::u32string text;
    uint16_t color;
  };
  std::vector<Row> rows;
  for (const Line& l : captions_)
    for (auto& row : wrap(l.text, kWidth / kLarge.width))
      rows.push_back({std::move(row), l.translated ? kRed : l.final ? kWhite : kGrey});
  if (rows.empty()) return c.centered(kLarge, 30, U"Listening…", kRed);
  const size_t visible = kHeight / kLarge.height;
  const size_t from = rows.size() > visible ? rows.size() - visible : 0;
  for (size_t i = from; i < rows.size(); ++i) c.text(kLarge, 0, static_cast<int>(i - from) * kLarge.height, rows[i].text, rows[i].color);
}

void Ui::drawAssistant(Canvas& c, uint32_t now) {
  if (assistant_ == AssistantState::Listening) return c.centered(kLarge, 30, U"Listening…", kRed);
  if (answer_.empty()) {
    static const char32_t* kDots[] = {U"Thinking   ", U"Thinking.  ", U"Thinking.. ", U"Thinking..."};
    redrawIn(now, 300);
    return c.centered(kLarge, 30, kDots[now / 300 % 4], kRed);
  }
  drawScroller(c, answerView_, kLarge, 0, assistant_ == AssistantState::Error ? kRed : kWhite, now);
}

void Ui::drawMusic(Canvas& c, uint32_t now) {
  if (title_.empty()) return c.centered(kLarge, 30, U"No music", kGrey);
  const uint32_t since = now - musicAt_;
  const int width = static_cast<int>(title_.size()) * kLarge.width;
  if (width <= kWidth) {
    c.centered(kLarge, 10, title_, kWhite);
  } else {
    // Runs around after a pause, with a gap before the title repeats.
    const int loop = width + 40;
    const int shift = since > kHoldMs ? static_cast<int>((since - kHoldMs) / 30 % loop) : 0;
    c.text(kLarge, -shift, 10, title_, kWhite);
    c.text(kLarge, loop - shift, 10, title_, kWhite);
    redrawIn(now, since > kHoldMs ? kFrameMs : kHoldMs - since);
  }
  c.centered(kSmall, 34, fit(artist_, 26), kRed);
  if (duration_ == 0) return;
  const uint32_t at = std::min<uint32_t>(duration_, position_ + (playing_ ? since / 1000 : 0));
  c.rect(4, 56, kWidth - 8, 3, kDim);
  c.rect(4, 56, (kWidth - 8) * at / duration_, 3, kRed);
  const std::u32string total = clockText(duration_);
  c.text(kSmall, 4, 64, clockText(at), kGrey);
  c.text(kSmall, kWidth - 4 - static_cast<int>(total.size()) * kSmall.width, 64, total, kGrey);
  if (!playing_) c.centered(kSmall, 64, U"Paused", kGrey);
  if (playing_ && at < duration_) redrawIn(now, 1000 - since % 1000);
}

void Ui::drawNotification(Canvas& c, uint32_t now) {
  drawScroller(c, notifyView_, kSmall, 28, kWhite, now);
  c.rect(0, 0, kWidth, 28, 0);
  c.text(kSmall, 0, 0, fit(notifyApp_, 26), kRed);
  c.text(kSmall, 0, 13, fit(notifyTitle_, 26), kWhite);
  redrawIn(now, notifyUntil_ - now);
}

void Ui::drawTimerBadge(Canvas& c, uint32_t now) {
  const uint32_t left = timerEnd_ - now;
  const std::u32string text = clockText((left + 999) / 1000);
  const int width = static_cast<int>(text.size()) * kSmall.width;
  const bool clock = mode_ == Mode::Clock;
  const int x = clock ? (kWidth - width) / 2 : kWidth - width - 2;
  const int y = clock ? 66 : 0;
  if (clock && !connected_) return redrawIn(now, 1000);
  c.rect(x - 2, y, width + 4, kSmall.height, 0);
  c.text(kSmall, x, y, text, kRed);
  redrawIn(now, left % 1000 ? left % 1000 : 1000);
}

}  // namespace vo
