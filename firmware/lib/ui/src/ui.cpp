#include "ui.h"

#include <algorithm>
#include <cmath>
#include <cstdio>

namespace vo {

namespace {

// Black is see-through on the glasses, so everything is light on black and nothing is boxed in.
constexpr uint16_t kWhite = rgb(255, 255, 255), kSoft = rgb(210, 210, 210), kGrey = rgb(146, 146, 146), kDim = rgb(60, 60, 60);
constexpr uint16_t kRed = rgb(239, 63, 64);

constexpr uint32_t kFrameMs = 33;          // while something moves
constexpr uint32_t kEnterMs = 240;         // a new view rises and fades in
constexpr uint32_t kHoldMs = 2500;         // before long text starts to scroll
constexpr uint32_t kRowMs = 1500;          // time to scroll one row
constexpr uint32_t kTimerDoneMs = 8000;
constexpr size_t kMaxCaptionLines = 8;
constexpr size_t kMaxAnswer = 4096;
constexpr int kAnswerWidth = kWidth - 6;   // leaves room for the scroll mark
constexpr int kNoteTop = 23, kNoteBottom = 72;
constexpr int kBadgeHeight = 18;           // text starts below a running timer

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

std::u32string fit(const std::u32string& s, const Font& f, int width) {
  if (f.width(s) <= width) return s;
  std::u32string out = s;
  while (!out.empty() && f.width(out + U"…") > width) out.pop_back();
  while (!out.empty() && out.back() == ' ') out.pop_back();
  return out + U"…";
}

// 0 to 1 and back, once per period.
float pulse(uint32_t now, uint32_t period, uint32_t delay = 0) {
  return 0.5f - 0.5f * std::cos(static_cast<float>((now - delay) % period) / period * 2 * 3.14159265f);
}

}  // namespace

// "Tue 29 Dec", or "29 Dec" without the weekday, for a day count since 1970-01-01.
std::u32string Ui::dateText(uint32_t days, bool weekday) const {
  static const char32_t* kDays[2][7] = {{U"Mon", U"Tue", U"Wed", U"Thu", U"Fri", U"Sat", U"Sun"},
                                        {U"Pon", U"Uto", U"Sre", U"Čet", U"Pet", U"Sub", U"Ned"}};
  static const char32_t* kMonths[2][12] = {
      {U"Jan", U"Feb", U"Mar", U"Apr", U"May", U"Jun", U"Jul", U"Aug", U"Sep", U"Oct", U"Nov", U"Dec"},
      {U"jan", U"feb", U"mar", U"apr", U"maj", U"jun", U"jul", U"avg", U"sep", U"okt", U"nov", U"dec"}};
  const uint32_t z = days + 719468, doe = z % 146097;
  const uint32_t yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
  const uint32_t doy = doe - (365 * yoe + yoe / 4 - yoe / 100), mp = (5 * doy + 2) / 153;
  char day[8];
  std::snprintf(day, sizeof day, serbian_ ? "%u. " : "%u ", unsigned(doy - (153 * mp + 2) / 5 + 1));
  return (weekday ? std::u32string(kDays[serbian_][(days + 3) % 7]) + U" " : U"") + ascii(day) + kMonths[serbian_][mp < 10 ? mp + 2 : mp - 10];
}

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

std::vector<std::u32string> wrap(const std::u32string& text, const Font& font, int width) {
  std::vector<std::u32string> rows;
  size_t at = 0;
  while (at < text.size()) {
    if (text[at] == ' ') {
      ++at;
      continue;
    }
    size_t end = at, space = at;
    for (int w = 0; end < text.size(); ++end) {
      w += font.find(text[end]).advance;
      if (text[end] == ' ')
        space = end;
      else if (w > width && end > at)
        break;
    }
    if (end < text.size() && space > at) end = space;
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
    captionTop_ = 0;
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
        captionTop_ = 0;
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
      mirror_ = flags & 1, rotated_ = flags & 2, serbian_ = flags & 4;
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
        if (captions_.size() > kMaxCaptionLines) {
          captionTop_ = std::max(0.0f, captionTop_ - static_cast<float>(captions_.front().rows.size() * kText.line));
          captions_.pop_front();
        }
        it = captions_.end() - 1;
      }
      it->final = flags & 1, it->translated = flags & 2, it->rows = wrap(text, kText, kWidth);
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
        answerView_.rows = wrap(displayText(answer_), kText, kAnswerWidth);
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
      if (notifyTitle_.empty()) std::swap(notifyApp_, notifyTitle_);
      notifyView_.restart(now);
      notifyView_.rows = wrap(displayText(body), kSmall, kAnswerWidth);
      // Long texts stay until they have scrolled through.
      const int hidden = static_cast<int>(notifyView_.rows.size()) * kSmall.line - (kNoteBottom - kNoteTop);
      const uint32_t scroll = hidden > 0 ? 2 * kHoldMs + hidden * kRowMs / kSmall.line : 0;
      notifyAt_ = now;
      notifyUntil_ = now + std::max<uint32_t>(seconds * 1000u, scroll);
      if (notifying_) shown_ = View::None;  // the next one enters like the first
      notifying_ = true;
      return touch(now);
    }
    case Type::Music: {
      const bool playing = r.u8() != 0;
      const uint16_t position = r.u16(), duration = r.u16();
      const std::u32string artist = displayText(r.str8()), title = displayText(r.text());
      if (!r.ok()) return;
      if (title != title_) titleAt_ = now;
      playing_ = playing, position_ = position, duration_ = duration, musicAt_ = now;
      artist_ = artist, title_ = title;
      if (mode_ == Mode::Music) touch(now);
      return;
    }
    case Type::Timer: {
      const uint32_t seconds = r.u32();
      const std::string label = r.text();
      if (!r.ok()) return;
      timing_ = seconds > 0 && seconds < 7 * 86400u;
      timerDone_ = false;
      timerStart_ = now, timerEnd_ = now + seconds * 1000u;
      timerLabel_ = displayText(label);
      return touch(now);
    }
    default:
      return;
  }
}

Ui::View Ui::view() const {
  if (passkey_ >= 0) return View::Passkey;
  if (timerDone_) return View::TimerDone;
  if (notifying_) return View::Notification;
  switch (mode_) {
    case Mode::Clock: return View::Clock;
    case Mode::Captions: return captions_.empty() ? View::Listening : View::Captions;
    case Mode::Assistant:
      if (assistant_ == AssistantState::Listening) return View::Listening;
      return answer_.empty() ? View::Thinking : View::Answer;
    case Mode::Music: return View::Music;
  }
  return View::Clock;
}

bool Ui::render(Canvas& c, uint32_t now) {
  if (notifying_ && reached(now, notifyUntil_)) notifying_ = false, touch(now);
  if (timing_ && reached(now, timerEnd_)) timing_ = false, timerDone_ = true, touch(now);
  if (timerDone_ && reached(now, timerEnd_ + kTimerDoneMs)) timerDone_ = false, touch(now);
  // Keeps the clock right when the millisecond counter wraps after 49 days.
  if (hasTime_ && now - timeAt_ >= 3600000u) timeBase_ += 3600, timeAt_ += 3600000u;

  if (!screenOn(now)) {
    shown_ = View::None, dirty_ = true;
    return false;
  }
  if (!dirty_ && !reached(now, nextDraw_)) return false;
  dirty_ = false;
  nextDraw_ = now + 60000;
  // Capped, so that nothing jumps after a pause in drawing.
  elapsed_ = std::min(now - lastDraw_, 2 * kFrameMs);
  lastDraw_ = now;

  c.clear();
  const View current = view();
  if (current != shown_) shown_ = current, shownAt_ = now;
  if (now - shownAt_ < kEnterMs) {
    const float left = 1 - static_cast<float>(now - shownAt_) / kEnterMs;
    // Notifications drop in from above, everything else rises.
    c.shift(static_cast<int>((current == View::Notification ? -14 : 8) * left * left), static_cast<uint8_t>(255 * (1 - left * left)));
    redrawIn(now, kFrameMs);
  }
  switch (current) {
    case View::Passkey: drawPasskey(c); return true;
    case View::TimerDone: drawTimerDone(c, now); return true;
    case View::Notification: drawNotification(c, now); return true;
    case View::Clock: drawClock(c, now); return true;
    case View::Captions: drawCaptions(c, now); break;
    case View::Listening: drawListening(c, now); break;
    case View::Thinking: drawThinking(c, now); break;
    case View::Answer: drawScroller(c, answerView_, kText, timing_ ? kBadgeHeight : 0, kHeight, assistant_ == AssistantState::Error ? kRed : kWhite, now); break;
    case View::Music: drawMusic(c, now); break;
    case View::None: break;
  }
  if (timing_) drawTimerBadge(c, now);
  return true;
}

void Ui::drawScroller(Canvas& c, Scroller& s, const Font& f, int top, int bottom, uint16_t color, uint32_t now) {
  const int view = bottom - top, total = static_cast<int>(s.rows.size()) * f.line, hidden = std::max(0, total - view);
  const bool moving = hidden > 0 && reached(now, s.holdUntil);
  if (moving) s.offset = std::min<float>(hidden, s.offset + static_cast<float>(elapsed_ * f.line) / kRowMs);
  if (s.offset < hidden) redrawIn(now, moving ? kFrameMs : s.holdUntil - now);
  const int offset = static_cast<int>(s.offset);
  c.clip(0, top, kWidth, view, 0, std::min(offset, 10), std::min(hidden - offset, 10));
  for (size_t i = 0; i < s.rows.size(); ++i) c.text(f, 0, top - offset + static_cast<int>(i) * f.line, s.rows[i], color);
  c.unclip();
  if (hidden > 0) {
    const float size = std::max(8.0f, static_cast<float>(view * view) / total);
    c.capsule(kWidth - 2, top, 2, view, kDim);
    c.capsule(kWidth - 2, top + (view - size) * s.offset / hidden, 2, size, kGrey);
  }
}

void Ui::drawPasskey(Canvas& c) {
  char code[8];
  std::snprintf(code, sizeof code, "%06u", unsigned(passkey_ % 1000000));
  c.centered(kSmall, 4, serbian_ ? U"Unesi ovaj kod u telefon" : U"Enter this code on the phone", kGrey);
  c.centered(kDigits, 22, ascii(code), kRed);
}

void Ui::drawTimerDone(Canvas& c, uint32_t now) {
  const float wave = static_cast<float>((now - timerEnd_) % 1200) / 1200;
  c.circle(80, 25, 6, kRed);
  c.arc(80, 25, 9 + 14 * wave, 2, 0, 1, kRed, static_cast<uint8_t>(230 * (1 - wave)));
  c.centered(kText, 54, fit(!timerLabel_.empty() ? timerLabel_ : serbian_ ? U"Vreme je isteklo" : U"Time's up", kText, kWidth), kWhite);
  redrawIn(now, kFrameMs);
}

void Ui::drawClock(Canvas& c, uint32_t now) {
  constexpr int kRow = 62;
  if (hasTime_) {
    const uint32_t local = unixNow(now) + utcOffset_;
    unsigned hour = local / 3600 % 24;
    if (!clock24_) hour = hour % 12 ? hour % 12 : 12;
    char out[12];
    std::snprintf(out, sizeof out, clock24_ ? "%02u:%02u" : "%u:%02u", hour, unsigned(local / 60 % 60));
    c.centered(kDigits, 3, ascii(out), kWhite);
    if (connected_) c.text(kSmall, 2, kRow, dateText(local / 86400, !timing_), kGrey);
    redrawIn(now, 60000 - (local % 60 * 1000 + (now - timeAt_) % 1000));
  } else {
    c.centered(kText, 26, U"Vision One", kWhite);
  }
  if (!connected_) {
    c.circle(6, kRow + 8.5f, 2.5f, kRed);
    c.text(kSmall, 13, kRow, serbian_ ? U"Nema telefona" : U"No phone", kGrey);
  }
  if (battery_ >= 0) {
    const int level = std::min(battery_, 100);
    const uint16_t color = level <= 15 ? kRed : kGrey;
    char out[8];
    std::snprintf(out, sizeof out, "%d%%", level);
    const std::u32string text = ascii(out);
    c.capsule(kWidth - 22, kRow + 6, 20, 5, kDim);
    c.capsule(kWidth - 22, kRow + 6, std::max(5, level * 20 / 100), 5, level <= 15 ? kRed : kWhite);
    c.text(kSmall, kWidth - 26 - kSmall.width(text), kRow, text, color);
  }
  if (timing_) drawTimerBadge(c, now);
}

void Ui::drawCaptions(Canvas& c, uint32_t now) {
  int total = 0;
  for (const Line& l : captions_) total += static_cast<int>(l.rows.size()) * kText.line;
  const int top = timing_ ? kBadgeHeight : 0, view = kHeight - top;
  const float target = std::max(0, total - view);
  const float gap = target - captionTop_;
  if (std::fabs(gap) < 0.6f) {
    captionTop_ = target;
  } else {
    // Slides up quickly at first, then settles.
    captionTop_ += gap * std::min(1.0f, static_cast<float>(elapsed_) / 90);
    redrawIn(now, kFrameMs);
  }
  int y = top - static_cast<int>(captionTop_ + 0.5f);
  c.clip(0, top, kWidth, view, 0, std::min<int>(captionTop_, 14));
  for (const Line& l : captions_)
    for (const auto& row : l.rows) {
      c.text(kText, 0, y, row, l.translated ? kRed : l.final ? kWhite : kGrey);
      y += kText.line;
    }
  c.unclip();
}

void Ui::drawListening(Canvas& c, uint32_t now) {
  static const uint16_t kPeriods[] = {900, 700, 1100, 800, 1000};
  for (int i = 0; i < 5; ++i) {
    const float h = 6 + (i == 2 ? 26 : i % 2 ? 20 : 12) * pulse(now, kPeriods[i], i * 130);
    c.capsule(58 + i * 10, 30 - h / 2, 4, h, kRed);
  }
  c.centered(kSmall, 58, serbian_ ? U"Slušam" : U"Listening", kGrey);
  redrawIn(now, kFrameMs);
}

void Ui::drawThinking(Canvas& c, uint32_t now) {
  for (int i = 0; i < 3; ++i) {
    const float p = pulse(now + 1200, 1200, i * 180);
    c.circle(64 + i * 16, 38 - 5 * p, 4, kRed, static_cast<uint8_t>(90 + 165 * p));
  }
  redrawIn(now, kFrameMs);
}

void Ui::drawMusic(Canvas& c, uint32_t now) {
  if (title_.empty()) return c.centered(kText, 30, serbian_ ? U"Ništa ne svira" : U"Nothing playing", kGrey);
  const int width = kText.width(title_);
  if (width <= kWidth) {
    c.centered(kText, 8, title_, kWhite);
  } else {
    // Runs around after a pause, with a gap before the title repeats.
    const uint32_t since = (now - titleAt_) % (kHoldMs + (width + 36) * 28u);
    const int shift = since > kHoldMs ? static_cast<int>((since - kHoldMs) / 28) : 0;
    c.clip(0, 0, kWidth, kHeight, shift ? 12 : 0);
    c.text(kText, -shift, 8, title_, kWhite);
    c.text(kText, width + 36 - shift, 8, title_, kWhite);
    c.unclip();
    redrawIn(now, shift ? kFrameMs : kHoldMs - since + 1);
  }
  constexpr int kBars = 15;
  const std::u32string artist = fit(artist_, kSmall, kWidth - 2 * kBars);
  const int left = (kWidth - kSmall.width(artist) - kBars) / 2;
  for (int i = 0; i < 3; ++i) {
    static const uint16_t kPeriods[] = {620, 480, 760};
    const float h = playing_ ? 3 + 7 * pulse(now, kPeriods[i], i * 90) : 3;
    c.capsule(left + i * 4, 43 - h, 2, h, kRed);
  }
  c.text(kSmall, left + kBars, 31, artist, kSoft);
  if (playing_) redrawIn(now, 80);

  if (duration_ == 0) return;
  const uint32_t at = std::min<uint32_t>(duration_, position_ + (playing_ ? (now - musicAt_) / 1000 : 0));
  c.capsule(2, 55, kWidth - 4, 4, kDim);
  c.capsule(2, 55, std::max(4.0f, static_cast<float>((kWidth - 4) * at) / duration_), 4, kRed);
  const std::u32string total = clockText(duration_);
  c.text(kSmall, 2, 62, clockText(at), kGrey);
  c.text(kSmall, kWidth - 2 - kSmall.width(total), 62, total, kGrey);
  if (!playing_ && !timing_) c.centered(kSmall, 62, serbian_ ? U"Pauza" : U"Paused", kGrey);
}

void Ui::drawNotification(Canvas& c, uint32_t now) {
  const std::u32string app = fit(notifyApp_, kSmall, 60);
  const int appWidth = kSmall.width(app);
  c.capsule(0, 3, 3, 15, kRed);
  c.text(kText, 8, 0, fit(notifyTitle_, kText, kWidth - 8 - (appWidth ? appWidth + 8 : 0)), kWhite);
  c.text(kSmall, kWidth - appWidth, 3, app, kGrey);
  drawScroller(c, notifyView_, kSmall, kNoteTop, kNoteBottom, kSoft, now);
  const float left = static_cast<float>(notifyUntil_ - now) / (notifyUntil_ - notifyAt_);
  c.capsule(0, 76, kWidth, 2, kDim);
  c.capsule(0, 76, std::max(2.0f, kWidth * left), 2, kGrey);
  redrawIn(now, std::min<uint32_t>(60, notifyUntil_ - now));
}

void Ui::drawTimerBadge(Canvas& c, uint32_t now) {
  const uint32_t left = timerEnd_ - now;
  const std::u32string text = clockText((left + 999) / 1000);
  const int width = kSmall.width(text) + 13;
  const bool below = shown_ == View::Clock || shown_ == View::Music;
  const int x = below ? 60 : kWidth - width - 1, y = below ? 62 : 0;
  c.arc(x + 5, y + 8.5f, 5, 2, 0, 1, kDim);
  c.arc(x + 5, y + 8.5f, 5, 2, 0, static_cast<float>(left) / (timerEnd_ - timerStart_), kRed);
  c.text(kSmall, x + 13, y, text, kWhite);
  redrawIn(now, left % 1000 ? left % 1000 : 1000);
}

}  // namespace vo
