// Everything the glasses show. Takes protocol messages in and draws on a Canvas.
// Time comes in as milliseconds from any wrapping 32-bit clock.
#pragma once

#include <deque>
#include <string>
#include <vector>

#include "canvas.h"
#include "protocol.h"

namespace vo {

// UTF-8 to displayable characters: drops emoji, joiners and control characters, folds whitespace.
std::u32string displayText(const std::string& utf8);

// Breaks text into rows of at most `columns`, at spaces where possible.
std::vector<std::u32string> wrap(const std::u32string& text, size_t columns);

class Ui {
 public:
  void onMessage(const std::vector<uint8_t>& message, uint32_t now);
  void setConnected(bool connected, uint32_t now);
  void setPasskey(int32_t code, uint32_t now);  // negative hides it
  void setBattery(int percent);                 // negative means unknown

  // Redraws when something changed. Returns true when the canvas has a new picture.
  bool render(Canvas& canvas, uint32_t now);

  bool screenOn(uint32_t now) const;
  uint8_t brightness() const { return brightness_; }
  bool mirror() const { return mirror_; }
  bool rotated() const { return rotated_; }

 private:
  struct Line {
    uint16_t id;
    bool final, translated;
    std::u32string text;
  };
  // Text that scrolls up by itself once it no longer fits.
  struct Scroller {
    std::vector<std::u32string> rows;
    uint32_t holdUntil = 0, last = 0;
    float offset = 0;
    void restart(uint32_t now);
  };

  void touch(uint32_t now);
  void redrawIn(uint32_t now, uint32_t ms);
  void drawScroller(Canvas& c, Scroller& s, const Font& f, int top, uint16_t color, uint32_t now);
  void drawClock(Canvas& c, uint32_t now);
  void drawCaptions(Canvas& c);
  void drawAssistant(Canvas& c, uint32_t now);
  void drawMusic(Canvas& c, uint32_t now);
  void drawNotification(Canvas& c, uint32_t now);
  void drawTimerBadge(Canvas& c, uint32_t now);
  uint32_t unixNow(uint32_t now) const { return timeBase_ + (now - timeAt_) / 1000; }

  bool dirty_ = true;
  uint32_t nextDraw_ = 0;
  uint32_t lastActivity_ = 0;
  bool connected_ = false;
  int32_t passkey_ = -1;
  int battery_ = -1;
  Mode mode_ = Mode::Clock;

  bool hasTime_ = false, clock24_ = true;
  uint32_t timeBase_ = 0, timeAt_ = 0;
  int32_t utcOffset_ = 0;

  uint8_t brightness_ = 100, screenOff_ = 0;
  bool mirror_ = false, rotated_ = false;

  std::deque<Line> captions_;

  AssistantState assistant_ = AssistantState::Listening;
  std::string answer_;
  Scroller answerView_;

  bool notifying_ = false;
  uint32_t notifyUntil_ = 0;
  std::u32string notifyApp_, notifyTitle_;
  Scroller notifyView_;

  bool playing_ = false;
  uint16_t position_ = 0, duration_ = 0;
  uint32_t musicAt_ = 0;
  std::u32string artist_, title_;

  bool timing_ = false, timerDone_ = false;
  uint32_t timerEnd_ = 0;
  std::u32string timerLabel_;
};

}  // namespace vo
