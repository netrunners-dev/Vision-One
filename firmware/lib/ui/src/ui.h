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

// Breaks text into rows no wider than `width` pixels, at spaces where possible.
std::vector<std::u32string> wrap(const std::u32string& text, const Font& font, int width);

class Ui {
 public:
  void onMessage(const std::vector<uint8_t>& message, uint32_t now);
  void setConnected(bool connected, uint32_t now);
  void setPasskey(int32_t code, uint32_t now);  // negative hides it
  void setBattery(int percent);                 // negative means unknown
  void setUpdate(int percent, uint32_t now);    // progress of a new program, negative hides it
  void listen(bool on, uint32_t now);           // the assistant before the phone says so, or the clock again
  void touch(uint32_t now);                     // turns the screen on, or keeps it on
  bool tap(uint32_t now);                       // a double tap, false when only the phone knows what to do
  bool asking() const { return asking_ && !answered_ && view() == View::Question; }
  void answer(bool yes, uint32_t now);
  void setWorn(bool worn, uint32_t now);
  void setLook(LookStep step, float progress, uint32_t now);

  // Redraws when something changed or moves. Returns true when the canvas has a new picture.
  // Draws nothing while the screen is off.
  bool render(Canvas& canvas, uint32_t now);

  bool screenOn(uint32_t now) const;
  uint8_t brightness() const { return brightness_; }
  bool mirror() const { return mirror_; }
  bool rotated() const { return rotated_; }

 private:
  enum class View : uint8_t { None, Passkey, Update, Look, Question, TimerDone, Notification, Navigation, Clock, Captions, Listening, Thinking, Answer, Music };

  struct Line {
    uint16_t id;
    bool final, translated;
    std::vector<std::u32string> rows;
  };
  // Text that scrolls up by itself once it no longer fits.
  struct Scroller {
    std::vector<std::u32string> rows;
    uint32_t holdUntil = 0;
    float offset = 0;
    void restart(uint32_t now);
  };

  void redrawIn(uint32_t now, uint32_t ms);
  View view() const;
  void enter(Mode mode, uint32_t now);
  void drawScroller(Canvas& c, Scroller& s, const Font& f, int top, int bottom, uint16_t color, uint32_t now);
  void drawPages(Canvas& c, const std::vector<std::u32string>& rows, int x, int y, int most, uint32_t since, uint32_t now);
  void drawTitle(Canvas& c, const std::u32string& s, int x, int y, int width, bool centered, uint32_t since, uint32_t now);
  void drawPasskey(Canvas& c);
  void drawUpdate(Canvas& c);
  void drawLook(Canvas& c);
  void drawQuestion(Canvas& c, uint32_t now);
  void drawTimerDone(Canvas& c, uint32_t now);
  void drawClock(Canvas& c, uint32_t now);
  void drawCaptions(Canvas& c, uint32_t now);
  void drawListening(Canvas& c, uint32_t now);
  void drawThinking(Canvas& c, uint32_t now);
  void drawMusic(Canvas& c, uint32_t now);
  void drawNotification(Canvas& c, uint32_t now);
  void drawNavigation(Canvas& c, uint32_t now);
  int drawTimerBadge(Canvas& c, uint32_t now);
  int timerBadgeWidth(uint32_t now) const;
  std::u32string dateText(uint32_t days) const;
  bool waiting() const { return mode_ == Mode::Assistant && (assistant_ == AssistantState::Listening || assistant_ == AssistantState::Thinking); }
  uint32_t unixNow(uint32_t now) const { return timeBase_ + (now - timeAt_) / 1000; }

  bool dirty_ = true;
  uint32_t nextDraw_ = 0, lastDraw_ = 0, elapsed_ = 0;
  View shown_ = View::None;
  uint32_t shownAt_ = 0;
  uint32_t lastActivity_ = 0;
  bool connected_ = false;
  int32_t passkey_ = -1;
  int battery_ = -1, update_ = -1;
  bool worn_ = true;
  uint32_t steps_ = 0;
  LookStep look_ = LookStep::Unknown;
  float lookProgress_ = 0;
  uint32_t lookAt_ = 0;
  Mode mode_ = Mode::Clock;

  bool hasTime_ = false, clock24_ = true;
  uint32_t timeBase_ = 0, timeAt_ = 0;
  int32_t utcOffset_ = 0;

  uint8_t brightness_ = 100, screenOff_ = 0;
  bool mirror_ = false, rotated_ = false, serbian_ = false;

  std::deque<Line> captions_;
  float captionTop_ = 0;

  AssistantState assistant_ = AssistantState::Listening;
  std::string answer_;
  Scroller answerView_;

  bool notifying_ = false;
  uint32_t notifyAt_ = 0, notifyUntil_ = 0;
  std::u32string notifyApp_, notifyTitle_;
  Scroller notifyView_;

  bool asking_ = false, answered_ = false, yes_ = false;
  uint32_t askAt_ = 0, askUntil_ = 0;
  std::vector<std::u32string> question_;

  // Whether the turn is close, and whether the wearer would rather see something else.
  bool navigating_ = false, turnClose_ = false, turnAway_ = false;
  uint32_t turnAt_ = 0, streetAt_ = 0;  // when they last came closer to it, and when it first showed
  uint8_t turnPart_ = 0, arrowSide_ = 0;
  std::vector<uint8_t> arrow_;
  std::u32string turnDistance_, turnUnit_;
  std::vector<std::u32string> street_, trip_;

  bool playing_ = false;
  uint16_t position_ = 0, duration_ = 0;
  uint32_t musicAt_ = 0, titleAt_ = 0;
  std::u32string artist_, title_;

  bool timing_ = false, timerDone_ = false;
  uint32_t timerStart_ = 0, timerEnd_ = 0;
  std::u32string timerLabel_;
};

}  // namespace vo
