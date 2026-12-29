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
constexpr uint32_t kAnsweredMs = 900;      // the answer to a question stays this long
constexpr uint32_t kLearnedMs = 2500;
constexpr size_t kMaxCaptionLines = 8;
constexpr size_t kMaxAnswer = 4096;
constexpr int kAnswerWidth = kWidth - 6;   // leaves room for the scroll mark
constexpr int kNoteTop = 23, kNoteBottom = 72;
constexpr int kBadgeHeight = 18;           // text starts below a running timer
constexpr int kEdge = 3;                   // everything but text to read keeps away from the sides
constexpr int kRing = 16;                  // the ring of a timer, with the space next to it
constexpr int kArrow = 48;                 // the arrow of a turn
constexpr int kTripRow = 59;
constexpr uint32_t kTurnMs = 20000;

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

// Pictures of a few blocks. Every row is a number, its highest bit is on the left.
void blocks(Canvas& c, int x, int y, int size, int columns, std::initializer_list<uint16_t> rows, uint16_t color) {
  for (const uint16_t row : rows) {
    for (int i = 0; i < columns; ++i)
      if (row >> (columns - 1 - i) & 1) c.rect(x + i * size, y, size, size, color);
    y += size;
  }
}

// Everything that moves or measures is made of square blocks, like the letters of the logo.
void blockBar(Canvas& c, int y, int height, float part) {
  constexpr int kStep = 6, kCount = (kWidth - 2 * kEdge + 2) / kStep;
  const int lit = std::lround(part * kCount);
  for (int i = 0; i < kCount; ++i) c.rect(kEdge + i * kStep, y, kStep - 2, height, i < lit ? kRed : kDim);
}

// A ring of eight blocks around a gap, lit clockwise from the top.
void blockRing(Canvas& c, int x, int y, int size, int gap, uint8_t lit) {
  static const uint8_t kPlaces[8][2] = {{1, 0}, {2, 0}, {2, 1}, {2, 2}, {1, 2}, {0, 2}, {0, 1}, {0, 0}};
  for (int i = 0; i < 8; ++i)
    c.rect(x + kPlaces[i][0] * (size + gap), y + kPlaces[i][1] * (size + gap), size, size, lit >> i & 1 ? kRed : kDim);
}

// 0 to 1 and back, once per period.
float pulse(uint32_t now, uint32_t period, uint32_t delay = 0) {
  return 0.5f - 0.5f * std::cos(static_cast<float>((now - delay) % period) / period * 2 * 3.14159265f);
}

// Columns of blocks that jump with the sound. y is the bottom.
void equalizer(Canvas& c, int x, int y, int columns, int rows, int size, int gap, uint32_t now, bool moving) {
  static const uint16_t kPeriods[] = {900, 700, 1100, 800, 1000, 620, 760};
  for (int i = 0; i < columns; ++i) {
    const int height = moving ? 1 + std::lround((rows - 1) * pulse(now, kPeriods[i % 7], i * 130)) : 1;
    for (int j = 0; j < height; ++j) c.rect(x + i * (size + gap), y - size - j * (size + gap), size, size, kRed);
  }
}

}  // namespace

// "Tue 29 Dec" for a day count since 1970-01-01.
std::u32string Ui::dateText(uint32_t days) const {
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
  return kDays[serbian_][(days + 3) % 7] + (U" " + ascii(day)) + kMonths[serbian_][mp < 10 ? mp + 2 : mp - 10];
}

std::u32string displayText(const std::string& utf8) {
  std::u32string out;
  for (size_t pos = 0; pos < utf8.size();) {
    char32_t c = utf8Next(utf8, pos);
    if (c == '\n' || c == '\r' || c == '\t' || c == 0xA0 || (c >= 0x2000 && c <= 0x200A) || c == 0x202F) c = ' ';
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
  passkey_ = update_ = -1;
  if (!connected) {
    mode_ = Mode::Clock;
    captions_.clear();
    captionTop_ = 0;
    answer_.clear();
    answerView_.restart(now);
    notifying_ = asking_ = navigating_ = false;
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

void Ui::setUpdate(int percent, uint32_t now) {
  if (percent == update_) return;
  update_ = percent;
  touch(now);
}

void Ui::listen(bool on, uint32_t now) {
  enter(on ? Mode::Assistant : Mode::Clock, now);
  answer_.clear();
  assistant_ = AssistantState::Listening;
  touch(now);
}

bool Ui::tap(uint32_t now) {
  const bool off = !screenOn(now);
  touch(now);
  if (off) return true;
  switch (view()) {
    case View::TimerDone: timerDone_ = false; return true;
    case View::Notification: notifying_ = false; return true;
    case View::Navigation:
      if (mode_ == Mode::Clock) return false;
      return turnAway_ = true;  // back to what it covers
    case View::Passkey:
    case View::Update:
    case View::Look: return true;  // there is nothing to change
    default: return false;
  }
}

void Ui::answer(bool yes, uint32_t now) {
  answered_ = true, yes_ = yes;
  askUntil_ = now + kAnsweredMs;
  touch(now);
}

void Ui::setWorn(bool worn, uint32_t now) {
  worn_ = worn;
  touch(now);
}

void Ui::setLook(LookStep step, float progress, uint32_t now) {
  if (step == look_ && std::fabs(progress - lookProgress_) < 0.02f) return;
  if (step != look_) lookAt_ = now;
  look_ = step, lookProgress_ = progress;
  touch(now);
}

void Ui::enter(Mode mode, uint32_t now) {
  if (mode != mode_) {
    captions_.clear();
    captionTop_ = 0;
    answer_.clear();
    answerView_.restart(now);
    assistant_ = AssistantState::Listening;
    turnAway_ = turnClose_;  // it does not cover what somebody opens in front of it
  }
  mode_ = mode;
}

bool Ui::screenOn(uint32_t now) const {
  if (passkey_ >= 0 || update_ >= 0) return true;
  if (!worn_) return false;
  // Nobody should have to guess whether the assistant still listens or thinks.
  if (waiting()) return true;
  // Whoever walks up to a turn sees it all the way, and whoever stands in front of it does not need the light.
  if (view() == View::Navigation && turnClose_ && now - turnAt_ < kTurnMs) return true;
  return screenOff_ == 0 || asking_ || notifying_ || timerDone_ || now - lastActivity_ < screenOff_ * 1000u;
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
      enter(static_cast<Mode>(mode), now);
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
    case Type::Question: {
      const uint8_t seconds = r.u8();
      const std::u32string text = displayText(r.text());
      if (!r.ok()) return;
      if (seconds == 0) {
        if (asking_ && !answered_) asking_ = false, touch(now);  // an answer goes away by itself
        return;
      }
      question_ = wrap(text, kText, kWidth);
      if (asking_) shown_ = View::None;
      asking_ = true, answered_ = false;
      askAt_ = now, askUntil_ = now + seconds * 1000u;
      return touch(now);
    }
    case Type::StepsToday: {
      const uint32_t steps = r.u32();
      if (r.ok() && steps != steps_) steps_ = steps, dirty_ = true;
      return;
    }
    case Type::Navigation: {
      const uint8_t flags = r.u8(), part = r.u8(), side = r.u8();
      std::vector<uint8_t> arrow((side * side + 7) / 8);
      for (uint8_t& eight : arrow) eight = r.u8();
      const std::u32string distance = displayText(r.str8());
      const std::string trip = r.str8();
      const std::u32string street = displayText(r.text());
      if (!r.ok() || side > kArrow) return;
      dirty_ = true;
      if (!(flags & 1)) {
        navigating_ = false;
        return;
      }
      const int width = kWidth - 2 * kEdge - (side ? kArrow + 8 : 0);
      const std::vector<std::u32string> rows = wrap(street, kText.width(street) <= width ? kText : kSmall, width);
      // A new turn is worth a look, and so is one that comes close. The distance alone is not.
      const bool turned = !navigating_ || arrow != arrow_ || rows != street_, close = flags & 2;
      if (turned) turnAway_ = false, streetAt_ = now;
      if (turned && shown_ == View::Navigation) shown_ = View::None;  // it enters like the first one
      if (turned || (close && !turnClose_)) touch(now);
      navigating_ = true, turnClose_ = close, turnPart_ = std::min<uint8_t>(part, 100);
      arrowSide_ = side, arrow_ = arrow, street_ = rows;
      const size_t gap = distance.rfind(' ');
      const std::u32string number = distance.substr(0, gap);
      if (turned || number != turnDistance_) turnAt_ = now;
      turnDistance_ = number, turnUnit_ = gap == std::u32string::npos ? U"" : distance.substr(gap + 1);
      trip_.clear();
      for (size_t at = 0, end; at < trip.size(); at = end + 1) {
        end = std::min(trip.find('\n', at), trip.size());
        if (const std::u32string one = displayText(trip.substr(at, end - at)); !one.empty()) trip_.push_back(one);
      }
      return;
    }
    default:
      return;
  }
}

Ui::View Ui::view() const {
  if (passkey_ >= 0) return View::Passkey;
  if (update_ >= 0) return View::Update;
  if (look_ != LookStep::Unknown) return View::Look;
  if (asking_) return View::Question;
  if (timerDone_) return View::TimerDone;
  if (notifying_) return View::Notification;
  if (navigating_ && (mode_ == Mode::Clock || (turnClose_ && !turnAway_ && !waiting()))) return View::Navigation;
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
  if ((look_ == LookStep::Known || look_ == LookStep::Failed) && reached(now, lookAt_ + kLearnedMs)) look_ = LookStep::Unknown, touch(now);
  if (asking_ && reached(now, askUntil_)) asking_ = false, touch(now);
  if (notifying_ && reached(now, notifyUntil_)) notifying_ = false, touch(now);
  // A timer that ends during a question waits for the answer.
  if (timing_ && reached(now, timerEnd_) && !asking_) timing_ = false, timerDone_ = true, timerEnd_ = now, touch(now);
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
    case View::Update: drawUpdate(c); return true;
    case View::Look: drawLook(c); return true;
    case View::Question: drawQuestion(c, now); return true;
    case View::TimerDone: drawTimerDone(c, now); return true;
    case View::Notification: drawNotification(c, now); return true;
    case View::Clock: drawClock(c, now); return true;
    case View::Captions: drawCaptions(c, now); break;
    case View::Listening: drawListening(c, now); break;
    case View::Thinking: drawThinking(c, now); break;
    case View::Answer: drawScroller(c, answerView_, kText, timing_ ? kBadgeHeight : 0, kHeight, assistant_ == AssistantState::Error ? kRed : kWhite, now); break;
    case View::Music: drawMusic(c, now); break;
    case View::Navigation: drawNavigation(c, now); break;
    case View::None: break;
  }
  if (timing_) drawTimerBadge(c, now);
  return true;
}

void Ui::drawScroller(Canvas& c, Scroller& s, const Font& f, int top, int bottom, uint16_t color, uint32_t now) {
  const int view = bottom - top, total = static_cast<int>(s.rows.size()) * f.line, hidden = std::max(0, total - view);
  const bool moving = hidden > 0 && reached(now, s.holdUntil);
  if (moving && s.offset < hidden) {
    s.offset = std::min<float>(hidden, s.offset + static_cast<float>(elapsed_ * f.line) / kRowMs);
    lastActivity_ = now;  // the screen stays on until everything was there to read
  }
  if (s.offset < hidden) redrawIn(now, moving ? kFrameMs : s.holdUntil - now);
  const int offset = static_cast<int>(s.offset);
  c.clip(0, top, kWidth, view, 0, 0, std::min(offset, 10), std::min(hidden - offset, 10));
  for (size_t i = 0; i < s.rows.size(); ++i) c.text(f, 0, top - offset + static_cast<int>(i) * f.line, s.rows[i], color);
  c.unclip();
  if (hidden > 0) {
    const float size = std::max(8.0f, static_cast<float>(view * view) / total);
    c.rect(kWidth - 2, top, 2, view, kDim);
    c.rect(kWidth - 2, top + static_cast<int>((view - size) * s.offset / hidden), 2, static_cast<int>(size), kRed);
  }
}

// Small text of which only some rows fit. The next ones follow after a pause, and after the last it starts again.
void Ui::drawPages(Canvas& c, const std::vector<std::u32string>& rows, int x, int y, int most, uint32_t since, uint32_t now) {
  constexpr uint32_t kPageMs = 2400, kSlideMs = 300;
  const int count = rows.size(), pages = std::max(1, (count + most - 1) / most), hidden = std::max(0, count - most);
  const int page = since / kPageMs % pages;
  const uint32_t stays = kPageMs - kSlideMs, at = since % kPageMs;
  const int here = std::min(page * most, hidden), next = page + 1 < pages ? std::min(here + most, hidden) : 0;
  int offset = here * kSmall.line;
  if (hidden > 0 && at > stays) offset += (next - here) * kSmall.line * static_cast<int>(at - stays) / static_cast<int>(kSlideMs);
  if (hidden > 0) c.clip(x, y, kWidth - x, most * kSmall.line), redrawIn(now, at < stays ? stays - at + 1 : kFrameMs);
  for (int i = 0; i < count; ++i) c.text(kSmall, x, y - offset + i * kSmall.line, rows[i], kSoft);
  c.unclip();
}

// A name in the brand font. One that is too long runs around after a pause, and fades out at the sides.
void Ui::drawTitle(Canvas& c, const std::u32string& s, int x, int y, int width, bool centered, uint32_t since, uint32_t now) {
  constexpr int kGap = 32, kFade = 16;
  constexpr uint32_t kStepMs = 26, kTitleHoldMs = 1500;
  const bool brand = kTitle.has(s);  // it has no Cyrillic, for example
  const Font& f = brand ? kTitle : kText;
  if (!brand) y -= 2;
  const int length = f.width(s);
  if (length <= width) return c.text(f, centered ? x + (width - length) / 2 : x, y, s, kWhite);
  since %= kTitleHoldMs + (length + kGap) * kStepMs;
  const int shift = since > kTitleHoldMs ? static_cast<int>((since - kTitleHoldMs) / kStepMs) : 0;
  // While it waits, only the end that is cut off fades.
  c.clip(x, 0, width, kHeight, shift ? kFade : 0, kFade);
  c.text(f, x - shift, y, s, kWhite);
  c.text(f, x + length + kGap - shift, y, s, kWhite);
  c.unclip();
  redrawIn(now, shift ? kStepMs : kTitleHoldMs - since + 1);
}

void Ui::drawPasskey(Canvas& c) {
  char code[8];
  std::snprintf(code, sizeof code, "%06u", unsigned(passkey_ % 1000000));
  c.centered(kSmall, 12, serbian_ ? U"Unesi ovaj kod u telefon" : U"Enter this code on the phone", kGrey);
  c.centered(kCode, 38, ascii(code), kRed);
}

void Ui::drawUpdate(Canvas& c) {
  char percent[8];
  std::snprintf(percent, sizeof percent, "%d", update_);
  c.centered(kSmall, 8, serbian_ ? U"Ažuriranje naočara" : U"Updating the glasses", kGrey);
  c.centered(kCode, 32, ascii(percent), kWhite);
  blockBar(c, 62, 6, update_ / 100.0f);
}

void Ui::drawLook(Canvas& c) {
  const bool up = look_ == LookStep::Up;
  const char32_t* const text = look_ == LookStep::Straight ? (serbian_ ? U"Gledaj pravo" : U"Look straight ahead")
                               : up                        ? (serbian_ ? U"Pogledaj gore" : U"Now look up")
                               : look_ == LookStep::Known  ? (serbian_ ? U"Zapamćeno" : U"Got it")
                                                           : (serbian_ ? U"Nije uspelo" : U"That did not work");
  if (up) blocks(c, 66, 8, 4, 7, {0b0001000, 0b0011100, 0b0111110, 0b1111111}, kRed);
  if (look_ == LookStep::Straight) c.rect(74, 10, 12, 12, kRed);
  if (look_ == LookStep::Known) blocks(c, 64, 6, 4, 8, {0b00000001, 0b00000011, 0b10000110, 0b11001100, 0b01111000, 0b00110000}, kRed);
  c.centered(kText, 34, text, kWhite);
  if (up || look_ == LookStep::Straight) blockBar(c, 64, 6, lookProgress_);
}

// The arrows show how to answer.
void Ui::drawQuestion(Canvas& c, uint32_t now) {
  constexpr int kBottom = 52;
  const int rows = std::min<int>(question_.size(), kBottom / kText.line);
  for (int i = 0; i < rows; ++i) c.centered(kText, (kBottom - rows * kText.line) / 2 + i * kText.line, question_[i], kWhite);
  const auto option = [&](bool yes, const char32_t* text) {
    if (answered_ && yes != yes_) return;
    const int width = 20 + kSmall.width(text), x = (yes ? kWidth / 4 : kWidth * 3 / 4) - width / 2;
    if (yes)
      blocks(c, x + 2, 55, 2, 5, {0b00100, 0b01110, 0b11111, 0, 0, 0b11111, 0b01110, 0b00100}, kRed);
    else
      blocks(c, x - 1, 58, 2, 8, {0b00100100, 0b01100110, 0b11100111, 0b01100110, 0b00100100}, kRed);
    c.text(kSmall, x + 20, 55, text, answered_ ? kWhite : kSoft);
  };
  option(true, serbian_ ? U"Da" : U"Yes");
  option(false, serbian_ ? U"Ne" : U"No");
  if (answered_) return redrawIn(now, askUntil_ - now);
  blockBar(c, 77, 2, static_cast<float>(askUntil_ - now) / (askUntil_ - askAt_));
  redrawIn(now, std::min<uint32_t>(100, askUntil_ - now));
}

void Ui::drawTimerDone(Canvas& c, uint32_t now) {
  // Corners and sides take turns.
  blockRing(c, 64, 9, 10, 1, (now - timerEnd_) / 300 % 2 ? 0xAA : 0x55);
  c.rect(75, 20, 10, 10, kRed);
  c.centered(kText, 54, fit(!timerLabel_.empty() ? timerLabel_ : serbian_ ? U"Vreme je isteklo" : U"Time's up", kText, kWidth), kWhite);
  redrawIn(now, 300 - (now - timerEnd_) % 300);
}

void Ui::drawClock(Canvas& c, uint32_t now) {
  constexpr int kRow = 62;
  std::u32string left;
  if (hasTime_) {
    const int top = steps_ ? 18 : 13;  // makes room for the steps
    const uint32_t local = unixNow(now) + utcOffset_;
    unsigned hour = local / 3600 % 24;
    if (!clock24_) hour = hour % 12 ? hour % 12 : 12;
    char hours[8], minutes[8];
    std::snprintf(hours, sizeof hours, clock24_ ? "%02u" : "%u", hour);
    std::snprintf(minutes, sizeof minutes, "%02u", unsigned(local / 60 % 60));
    // The last digit ends with a gap that does not count.
    int x = (kWidth + 6 - kClock.width(ascii(hours) + U":" + ascii(minutes))) / 2;
    c.text(kClock, x, top, ascii(hours), kWhite);
    c.text(kClock, x += kClock.width(ascii(hours)), top, U":", kRed);
    c.text(kClock, x + kClock.width(U":"), top, ascii(minutes), kWhite);
    left = dateText(local / 86400);
    redrawIn(now, 60000 - (local % 60 * 1000 + (now - timeAt_) % 1000));
  } else {
    c.text(kTitle, 41, 6, U"VISION", kWhite);
    c.text(kCode, 40, 26, U"ONE", kRed);
  }
  if (steps_ && hasTime_) {
    std::string digits = std::to_string(steps_);
    for (int i = static_cast<int>(digits.size()) - 3; i > 0; i -= 3) digits.insert(i, serbian_ ? "." : ",");
    const std::u32string text(digits.begin(), digits.end());
    const int x = (kWidth - kSmall.width(text) - 15) / 2;
    blocks(c, x, 3, 1, 10, {0b0110000000, 0b1111000000, 0b1111000000, 0b1111000110, 0b0110001111, 0b0000001111, 0b1110001111, 0b1110000110, 0b0000000000, 0b0000000111, 0b0000000111}, kRed);
    c.text(kSmall, x + 15, 0, text, kGrey);
  }
  if (!connected_) left = serbian_ ? U"Nema telefona" : U"No phone";
  int end = 0;
  if (timing_) {
    end = drawTimerBadge(c, now);
  } else {
    if (!connected_) c.rect(kEdge, kRow + 5, 6, 6, kRed);
    const int x = connected_ ? kEdge : kEdge + 11;
    c.text(kSmall, x, kRow, left, kGrey);
    end = x + kSmall.width(left);
  }
  if (battery_ >= 0) {
    const int level = std::min(battery_, 100);
    const uint16_t color = level <= 15 ? kRed : kWhite;
    char out[8];
    std::snprintf(out, sizeof out, "%d%%", level);
    const std::u32string text = ascii(out);
    for (int i = 0; i < 4; ++i) c.rect(kWidth - kEdge - 22 + i * 6, kRow + 4, 4, 10, level > i * 25 ? color : kDim);
    // The blocks say enough when the number has no room.
    const int x = kWidth - kEdge - 27 - kSmall.width(text);
    if (x > end + 3) c.text(kSmall, x, kRow, text, color);
  }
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
  c.clip(0, top, kWidth, view, 0, 0, std::min<int>(captionTop_, 14));
  for (const Line& l : captions_)
    for (const auto& row : l.rows) {
      c.text(kText, 0, y, row, l.translated ? kRed : l.final ? kWhite : kGrey);
      y += kText.line;
    }
  c.unclip();
}

void Ui::drawListening(Canvas& c, uint32_t now) {
  equalizer(c, 53, 48, 7, timing_ ? 4 : 5, 6, 2, now, true);  // the badge of a timer is above it
  c.centered(kText, 58, serbian_ ? U"Slušam" : U"Listening", kWhite);
  redrawIn(now, 2 * kFrameMs);
}

void Ui::drawThinking(Canvas& c, uint32_t now) {
  // One block runs along a row and back, with a tail.
  constexpr int kCount = 7, kStepMs = 90;
  const int at = now / kStepMs % (2 * kCount - 2), head = at < kCount ? at : 2 * kCount - 2 - at;
  for (int i = 0; i < kCount; ++i) {
    const int behind = at < kCount ? head - i : i - head;
    c.rect(40 + i * 12, 36, 8, 8, kDim);
    if (behind >= 0 && behind < 3) c.rect(40 + i * 12, 36, 8, 8, kRed, 255 - behind * 90);
  }
  redrawIn(now, kStepMs - now % kStepMs);
}

void Ui::drawMusic(Canvas& c, uint32_t now) {
  if (title_.empty()) return c.centered(kText, 30, serbian_ ? U"Ništa ne svira" : U"Nothing playing", kGrey);
  drawTitle(c, title_, kEdge, 9, kWidth - 2 * kEdge, true, now - titleAt_, now);
  constexpr int kBars = 17;
  const std::u32string artist = fit(artist_, kSmall, kWidth - 2 * kBars);
  const int left = (kWidth - kSmall.width(artist) - kBars) / 2;
  equalizer(c, left, 46, 3, 3, 3, 1, now, playing_);
  c.text(kSmall, left + kBars, 33, artist, kSoft);
  if (playing_) redrawIn(now, 80);

  if (duration_ == 0) return;
  const uint32_t at = std::min<uint32_t>(duration_, position_ + (playing_ ? (now - musicAt_) / 1000 : 0));
  blockBar(c, 54, 4, static_cast<float>(at) / duration_);
  const std::u32string total = clockText(duration_);
  // A running timer sits between the two times. When all three do not fit, the timer matters more.
  const int middle = timerBadgeWidth(now);
  if (2 * (kEdge + kSmall.width(total) + 4) + middle <= kWidth) {
    c.text(kSmall, kEdge, 62, clockText(at), kGrey);
    c.text(kSmall, kWidth - kEdge - kSmall.width(total), 62, total, kGrey);
  }
  if (!playing_ && !timing_) c.centered(kSmall, 62, serbian_ ? U"Pauza" : U"Paused", kGrey);
}

void Ui::drawNotification(Canvas& c, uint32_t now) {
  const std::u32string app = fit(notifyApp_, kSmall, 60);
  const int appWidth = kSmall.width(app);
  c.rect(0, 4, 4, 13, kRed);
  drawTitle(c, notifyTitle_, 8, 2, kWidth - 8 - (appWidth ? appWidth + kEdge + 6 : 0), false, now - notifyAt_, now);
  c.text(kSmall, kWidth - kEdge - appWidth, 3, app, kGrey);
  drawScroller(c, notifyView_, kSmall, kNoteTop, kNoteBottom, kSoft, now);
  blockBar(c, 77, 2, static_cast<float>(notifyUntil_ - now) / (notifyUntil_ - notifyAt_));
  redrawIn(now, std::min<uint32_t>(60, notifyUntil_ - now));
}

// The arrow, how far it is and where to, and at the bottom what is left of the trip.
void Ui::drawNavigation(Canvas& c, uint32_t now) {
  const bool words = !turnDistance_.empty() || !street_.empty();
  if (arrowSide_ > 0) {
    const int size = kArrow / arrowSide_, x = words ? kEdge : (kWidth - kArrow) / 2;
    const uint8_t alpha = turnClose_ ? 255 - std::lround(170 * pulse(now, 900)) : 255;  // it beats when it is time
    for (int i = 0; i < arrowSide_ * arrowSide_; ++i)
      if (arrow_[i / 8] >> (7 - i % 8) & 1) c.rect(x + i % arrowSide_ * size, 4 + i / arrowSide_ * size, size, size, kWhite, alpha);
    if (turnClose_) redrawIn(now, kFrameMs);
  }
  const int left = arrowSide_ > 0 ? kEdge + kArrow + 8 : kEdge;
  const int width = kWidth - kEdge - left, unit = left + kCode.width(turnDistance_) + 1;
  if (kCode.has(turnDistance_) && unit + kText.width(turnUnit_) <= left + width) {
    c.text(kCode, left, 0, turnDistance_, kWhite);
    c.text(kText, unit, 8, turnUnit_, kGrey);
  } else {
    c.text(kText, left, 6, fit(turnDistance_ + U" " + turnUnit_, kText, width), kWhite);
  }
  // Without a distance the words are next to the middle of the arrow, and there is room for another row.
  const int most = turnDistance_.empty() ? 3 : 2, rows = std::min<int>(street_.size(), most);
  if (rows == 1 && kText.width(street_[0]) <= width)
    c.text(kText, left, most == 3 ? 18 : 31, street_[0], kSoft);
  else
    drawPages(c, street_, left, most == 3 ? 28 - rows * kSmall.line / 2 : 28, most, now - streetAt_, now);

  // A running timer sits between what is left and the time of arrival. What does not fit next to it stays away.
  const int middle = timerBadgeWidth(now), half = (kWidth - middle) / 2;
  const auto room = [&](const std::u32string& s) { return kEdge + kSmall.width(s) + 4 <= half; };
  if (!trip_.empty() && room(trip_.front())) c.text(kSmall, kEdge, kTripRow, trip_.front(), kGrey);
  if (trip_.size() > 1 && room(trip_.back())) c.text(kSmall, kWidth - kEdge - kSmall.width(trip_.back()), kTripRow, trip_.back(), kGrey);
  if (trip_.size() > 2 && !timing_) {
    const int from = kEdge + kSmall.width(trip_.front()), to = kWidth - kEdge - kSmall.width(trip_.back()), width = kSmall.width(trip_[1]);
    if (width + 12 <= to - from) c.text(kSmall, (from + to - width) / 2, kTripRow, trip_[1], kGrey);
  }
  blockBar(c, 77, 2, turnPart_ / 100.0f);
}

int Ui::timerBadgeWidth(uint32_t now) const { return timing_ ? kSmall.width(clockText((timerEnd_ - now + 999) / 1000)) + kRing : 0; }

// Returns where it ends.
int Ui::drawTimerBadge(Canvas& c, uint32_t now) {
  const uint32_t left = timerEnd_ - now;
  const std::u32string text = clockText((left + 999) / 1000);
  const int width = timerBadgeWidth(now);
  const bool middle = shown_ == View::Music || shown_ == View::Navigation;
  const int x = shown_ == View::Clock ? kEdge : middle ? (kWidth - width) / 2 : kWidth - kEdge - width;
  const int y = shown_ == View::Navigation ? kTripRow : shown_ == View::Clock || middle ? 62 : 0;
  const int lit = std::ceil(8.0f * left / (timerEnd_ - timerStart_));
  blockRing(c, x, y + 3, 3, 1, (1 << lit) - 1);
  c.text(kSmall, x + kRing, y, text, kWhite);
  redrawIn(now, left % 1000 ? left % 1000 : 1000);
  return x + width;
}

}  // namespace vo
