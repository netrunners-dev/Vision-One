// Host tests for the glasses UI. With a path as argument it also records frames for tools/preview.py.
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>

#include "ui.h"

using namespace vo;

static int failures = 0;
#define CHECK(cond)                                              \
  do {                                                           \
    if (!(cond)) {                                               \
      std::printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #cond); \
      ++failures;                                                \
    }                                                            \
  } while (0)

using Bytes = std::vector<uint8_t>;
static Bytes time(uint32_t utc, int16_t offset) { return Writer(Type::Time).u32(utc).u16(offset).u8(1).bytes(); }
static Bytes mode(Mode m) { return Writer(Type::Mode).u8(static_cast<uint8_t>(m)).bytes(); }
static Bytes caption(uint16_t id, uint8_t flags, const char* text) { return Writer(Type::Caption).u16(id).u8(flags).text(text).bytes(); }
static Bytes assistant(AssistantState s, const std::string& text = "") {
  return Writer(Type::Assistant).u8(static_cast<uint8_t>(s)).text(text).bytes();
}
static Bytes notification(const char* app, const char* title, const char* body) {
  return Writer(Type::Notification).u8(6).str8(app).str8(title).text(body).bytes();
}
static Bytes question(uint8_t seconds, const char* text) { return Writer(Type::Question).u8(seconds).text(text).bytes(); }
static Bytes screenOff(uint8_t seconds) { return Writer(Type::Display).u8(80).u8(seconds).u8(0).bytes(); }
static Bytes timer(uint32_t seconds, const char* label = "") { return Writer(Type::Timer).u32(seconds).text(label).bytes(); }
static Bytes music(bool playing, const char* artist, const char* title) {
  return Writer(Type::Music).u8(playing).u16(83).u16(200).str8(artist).text(title).bytes();
}

// An arrow to the left, 24 blocks wide.
static bool arrowBlock(int x, int y) {
  const bool stem = x >= 14 && x < 19 && y >= 8 && y < 23, bar = x >= 7 && x < 19 && y >= 8 && y < 13;
  return stem || bar || (x >= 1 && x < 9 && std::abs(2 * y - 20) <= 2 * (x - 1) + 1);
}
static Bytes navigation(const char* distance, const char* street, int part, bool close = false, bool mirrored = false, int side = 24,
                        const char* trip = "12 min\n900 m\n21:45") {
  Writer w(Type::Navigation);
  w.u8(close ? 3 : 1).u8(part).u8(side);
  uint8_t eight = 0;
  for (int i = 0; i < side * side; ++i) {
    eight = eight << 1 | arrowBlock((mirrored ? side - 1 - i % side : i % side) * 24 / side, i / side * 24 / side);
    if (i % 8 == 7) w.u8(eight);
  }
  if (side * side % 8) w.u8(eight << (8 - side * side % 8));
  return w.str8(distance).str8(trip).text(street).bytes();
}
static Bytes noNavigation() { return Writer(Type::Navigation).u8(0).u8(0).u8(0).str8("").str8("").text("").bytes(); }

constexpr uint32_t kUtc = 1798575420;  // 2026-12-29 20:17:00 UTC

static Bytes serbian() { return Writer(Type::Display).u8(80).u8(0).u8(4).bytes(); }

static Ui connected() {
  Ui ui;
  ui.setConnected(true, 0);
  ui.onMessage(time(kUtc, 60), 0);
  ui.setBattery(76);
  return ui;
}

static bool same(const Canvas& a, const Canvas& b) { return std::memcmp(a.data(), b.data(), sizeof(uint16_t) * kWidth * kHeight) == 0; }

static void play(Ui& ui, Canvas& c, uint32_t from, uint32_t to) {
  for (uint32_t t = from; t != to; ++t) ui.render(c, t);
}

static void text() {
  CHECK(displayText("  Zdravo 🙂 \n svete\t") == U"Zdravo svete");
  CHECK(displayText("a\xFF") == U"a\uFFFD");
  CHECK(displayText("9:45\u202FPM") == U"9:45 PM");
  const std::u32string sentence = U"Beograd je glavni grad Srbije i leži na ušću Save u Dunav";
  std::u32string joined;
  for (const auto& row : wrap(sentence, kText, kWidth)) {
    CHECK(!row.empty() && kText.width(row) <= kWidth && row.front() != ' ' && row.back() != ' ');
    joined += (joined.empty() ? U"" : U" ") + row;
  }
  CHECK(joined == sentence);
  const int exact = kText.width(U"jedan dva");
  CHECK(wrap(U"jedan dva", kText, exact).size() == 1 && wrap(U"jedan dva", kText, exact - 1).size() == 2);
  const auto longWord = wrap(std::u32string(60, 'm') + U" b", kText, kWidth);
  CHECK(longWord.size() > 3 && kText.width(longWord[0]) <= kWidth);
  CHECK(wrap(U"", kText, kWidth).empty() && wrap(U"   ", kText, kWidth).empty());
  CHECK(kCode.width(U"000000") <= kWidth && kClock.width(U"00:00") <= kWidth);
  CHECK(kTitle.has(U"Žal za mladošću, đače? Đak Café – Motörhead’s") && !kTitle.has(U"Ђурђевдан") && !kTitle.has(U"千本桜"));
  for (const char32_t c : U"ČčĆćĐđŠšŽžЂђЉљЊњЋћЏџ")
    if (c) CHECK(kText.find(c).width > 0 && &kText.find(c) != &kText.find(0xFFFD));
}

static void redraws() {
  Canvas c;
  Ui ui = connected();
  CHECK(ui.render(c, 0));
  play(ui, c, 1, 400);
  // The clock only redraws when the minute changes.
  CHECK(!ui.render(c, 400) && !ui.render(c, 59000) && ui.render(c, 60000) && !ui.render(c, 60050));
  // The same holds across a wrap of the millisecond counter.
  Ui late;
  const uint32_t start = 0xFFFFFFFFu - 29999;
  late.setConnected(true, start);
  late.onMessage(time(kUtc, 0), start);
  play(late, c, start, start + 400);
  CHECK(!late.render(c, start + 400) && !late.render(c, 20000) && late.render(c, 30000));
  // Bad messages change nothing.
  ui.onMessage({}, 60100);
  ui.onMessage({0x77, 1, 2}, 60100);
  ui.onMessage({0x03, 9}, 60100);
  ui.onMessage({0x02, 1}, 60100);
  CHECK(!ui.render(c, 60100));
}

static void behaviour() {
  Canvas a, b;
  // A notification returns to the mode that was showing.
  Ui ui = connected();
  ui.onMessage(mode(Mode::Captions), 0);
  ui.onMessage(caption(1, 1, "Dobro jutro"), 0);
  play(ui, a, 0, 500);
  ui.onMessage(notification("Viber", "Luka", "Stižem"), 500);
  play(ui, b, 500, 1000);
  CHECK(!same(a, b));
  play(ui, b, 1000, 7000);
  CHECK(same(a, b));

  // Captions end with the newest row at the bottom and then rest.
  Ui talk = connected();
  talk.onMessage(mode(Mode::Captions), 0);
  for (uint16_t i = 0; i < 20; ++i) {
    talk.onMessage(caption(i, 1, "Ovo je jedna malo duža rečenica za probu."), i * 1000);
    play(talk, a, i * 1000, i * 1000 + 1000);
  }
  CHECK(!talk.render(a, 20000));
  bool bottom = false;
  for (int y = kHeight - kText.line; y < kHeight; ++y)
    for (int x = 0; x < kWidth; ++x) bottom |= a.pixel(x, y) == 0xFFFF;
  CHECK(bottom);

  // A long answer scrolls to its end and then stops redrawing.
  Ui answer = connected();
  answer.onMessage(mode(Mode::Assistant), 0);
  std::string words;
  for (int i = 0; i < 60; ++i) words += "reka ";
  answer.onMessage(assistant(AssistantState::Append, words), 0);
  uint32_t last = 0;
  for (uint32_t t = 0; t < 60000; t += 10)
    if (answer.render(b, t)) last = t;
  CHECK(last > 10000 && last < 40000);

  // The screen turns off when idle, stops drawing, and comes back when something arrives.
  Ui idle = connected();
  idle.onMessage(Writer(Type::Display).u8(80).u8(30).u8(1).bytes(), 0);
  CHECK(idle.brightness() == 80 && idle.mirror() && !idle.rotated());
  CHECK(idle.screenOn(29000) && !idle.screenOn(31000) && !idle.render(a, 31000));
  idle.onMessage(notification("Viber", "Luka", "Hej"), 40000);
  CHECK(idle.screenOn(40000) && idle.render(a, 40000));

  // A finished timer shows even with the screen off, then goes away.
  Ui timer = connected();
  timer.onMessage(Writer(Type::Display).u8(80).u8(5).u8(0).bytes(), 0);
  timer.onMessage(Writer(Type::Timer).u32(60).text("Čaj").bytes(), 0);
  CHECK(!timer.render(a, 30000) && !timer.screenOn(30000));
  CHECK(timer.render(a, 60000) && timer.screenOn(60000));
  timer.render(a, 68000);
  CHECK(!timer.screenOn(74000));

  // Text never runs into the badge of a running timer.
  Ui both = connected();
  both.onMessage(Writer(Type::Timer).u32(300).text("").bytes(), 0);
  both.onMessage(mode(Mode::Assistant), 0);
  both.onMessage(assistant(AssistantState::Append, words), 0);
  for (uint32_t t = 0; t < 9000; t += 33) {
    both.render(a, t);
    for (int y = 0; t > 400 && y < 17; ++y) CHECK(a.pixel(10, y) == 0 && a.pixel(60, y) == 0);
  }

  // The battery never touches the date, the timer or the missing phone on its left.
  for (const bool serb : {false, true})
    for (const bool phone : {false, true})
      for (const uint32_t seconds : {0u, 300u, 36000u}) {
        const auto draw = [&](Canvas& c, int percent) {
          Ui full = connected();
          full.onMessage(Writer(Type::Display).u8(80).u8(0).u8(serb ? 4 : 0).bytes(), 0);
          full.setConnected(phone, 0);
          full.onMessage(Writer(Type::Timer).u32(seconds).text("").bytes(), 0);
          full.setBattery(percent);
          play(full, c, 0, 400);
        };
        draw(a, -1), draw(b, 100);
        int last = 0;
        for (int x = 0; x < kWidth; ++x)
          for (int y = 62; y < kHeight; ++y)
            if (a.pixel(x, y)) last = x;
        CHECK(last > 30 && last < kWidth - 28);
        for (int x = 0; x <= last + 3; ++x)
          for (int y = 62; y < kHeight; ++y) CHECK(a.pixel(x, y) == b.pixel(x, y));
      }

  // The times of a song never touch a running timer between them.
  for (const uint16_t length : {200, 754, 6000})
    for (const uint32_t seconds : {59u, 754u, 36000u}) {
      Ui song = connected();
      song.onMessage(mode(Mode::Music), 0);
      song.onMessage(Writer(Type::Music).u8(0).u16(length).u16(length).str8("A").text("B").bytes(), 0);
      song.onMessage(Writer(Type::Timer).u32(seconds).text("").bytes(), 0);
      play(song, a, 0, 400);
      const int badge = kSmall.width(seconds == 59 ? U"0:59" : seconds == 754 ? U"12:34" : U"10:00:00") + 16, left = (kWidth - badge) / 2;
      for (int y = 62; y < kHeight; ++y)
        for (int i = 0; i < 2; ++i) CHECK(!a.pixel(left - 1 - i, y) && !a.pixel(left + badge + i, y));
    }

  // A long name runs between the mark and the name of the app, and touches neither.
  Ui note = connected();
  note.onMessage(notification("Viber", "Nikola Ranđelović i Luka Rakić", "Zdravo"), 0);
  const int app = kWidth - 3 - kSmall.width(U"Viber");
  bool moved = false;
  for (uint32_t t = 0; t < 6000; t += 33) {
    note.render(a, t);
    if (t < 400) continue;
    if (t > 500) moved |= !same(a, b);
    b = a;
    for (int y = 0; y < 20; ++y) CHECK(!a.pixel(4, y) && !a.pixel(6, y) && !a.pixel(app - 2, y) && !a.pixel(app - 4, y));
  }
  CHECK(moved);

  // Losing the phone goes back to the clock and forgets what was on screen.
  ui.setConnected(false, 7000);
  play(ui, a, 7000, 7500);
  Ui fresh;
  fresh.setBattery(76);
  fresh.onMessage(time(kUtc, 60), 0);
  fresh.setConnected(false, 7000);
  play(fresh, b, 7000, 7500);
  CHECK(same(a, b));
}

static void wakeWord() {
  Canvas a, b;
  // The glasses listen before the phone says so, and look the same afterwards.
  Ui ui = connected(), told = connected();
  play(ui, a, 0, 500);
  ui.listen(true, 1000);
  told.onMessage(mode(Mode::Assistant), 1000);
  told.onMessage(assistant(AssistantState::Listening), 1000);
  play(ui, a, 1000, 1600), play(told, b, 1000, 1600);
  CHECK(same(a, b));
  // It works again while the last answer is still there.
  told.onMessage(assistant(AssistantState::Append, "42"), 1700);
  play(told, b, 1700, 2300);
  CHECK(!same(a, b));
  told.listen(true, 2400);
  play(ui, a, 1600, 3000), play(told, b, 2400, 3000);
  CHECK(same(a, b));
  // Without the phone the clock comes back.
  ui.listen(false, 3000);
  Ui clock = connected();
  play(ui, a, 3000, 3600), play(clock, b, 3000, 3600);
  CHECK(same(a, b));
}

static void newProgram() {
  Canvas a, b;
  Ui ui = connected();
  ui.onMessage(Writer(Type::Display).u8(100).u8(5).u8(0).bytes(), 0);
  ui.setUpdate(0, 0);
  play(ui, a, 0, 500);
  CHECK(!ui.render(a, 20000) && ui.screenOn(20000));  // stays on, and only draws when there is progress
  ui.onMessage(notification("Viber", "Luka Rakić", "Zdravo"), 20000);
  ui.setUpdate(50, 20000);
  play(ui, b, 20000, 20500);
  CHECK(!same(a, b));
  ui.setConnected(false, 21000);
  play(ui, a, 21000, 21600);
  CHECK(!same(a, b) && !ui.screenOn(30000));
}

static void questions() {
  Canvas before, a, b;
  Ui ui = connected();
  play(ui, before, 0, 500);
  CHECK(!ui.asking());
  ui.onMessage(question(10, "Luka Rakić?"), 500);
  play(ui, a, 500, 1500);
  CHECK(ui.asking() && !same(a, before));
  ui.answer(true, 1500);
  play(ui, b, 1500, 1700);
  CHECK(!ui.asking() && !same(a, b));  // shows the answer, and takes only one
  ui.onMessage(question(0, ""), 1700);
  play(ui, b, 1700, 2300);
  CHECK(!same(b, before));             // the phone does not cut it off
  play(ui, b, 2300, 3200);
  CHECK(same(b, before));

  // The next question replaces the answer to the one before it.
  ui.onMessage(question(10, "Luka Rakić?"), 4000);
  ui.answer(false, 5000);
  ui.onMessage(question(10, "Luka Primerić?"), 5100);
  CHECK(ui.asking());
  play(ui, a, 5100, 14000);
  CHECK(ui.asking() && !same(a, before));
  play(ui, a, 14000, 16000);  // nobody answers
  CHECK(!ui.asking() && same(a, before));
  ui.onMessage(question(10, "Luka Rakić?"), 20000);
  ui.onMessage(question(0, ""), 21000);
  CHECK(!ui.asking());

  // It comes before a message, and a timer that ends meanwhile waits for it.
  ui.onMessage(screenOff(5), 30000);
  ui.onMessage(timer(3), 30000);
  ui.onMessage(notification("Viber", "Luka", "Hej"), 30000);
  ui.onMessage(question(10, "Luka Rakić?"), 30000);
  play(ui, a, 30000, 39000);
  CHECK(ui.asking() && ui.screenOn(39000));
  ui.onMessage(question(0, ""), 39000);
  play(ui, a, 39000, 46500);
  CHECK(ui.screenOn(46500));
  play(ui, a, 46500, 53000);
  CHECK(!ui.screenOn(53000));
  ui.onMessage(question(10, "Luka Rakić?"), 54000);
  ui.setConnected(false, 55000);
  CHECK(!ui.asking());
}

static void taps() {
  Canvas clock, a;
  Ui ui = connected();
  play(ui, clock, 0, 500);
  CHECK(!ui.tap(500));  // the phone knows what comes after the clock
  ui.onMessage(screenOff(10), 1000);
  CHECK(!ui.screenOn(12000));
  CHECK(ui.tap(12000) && ui.screenOn(12000) && !ui.screenOn(23000));
  for (const Bytes& message : {notification("Viber", "Luka", "Hej"), timer(0)}) {
    ui.onMessage(message, 30000);
    if (message[0] == 0x14) ui.onMessage(timer(1), 28000);
    play(ui, a, 30000, 30500);
    CHECK(!same(a, clock));
    CHECK(ui.tap(30500));
    play(ui, a, 30500, 31000);
    CHECK(same(a, clock));
  }
  ui.onMessage(question(10, "Luka Rakić?"), 32000);
  CHECK(!ui.tap(32000) && ui.asking());
  ui.setPasskey(123456, 33000);
  CHECK(ui.tap(33000) && !ui.asking());
}

static void worn() {
  Canvas c;
  Ui ui = connected();
  ui.setWorn(false, 0);
  ui.onMessage(notification("Viber", "Luka", "Hej"), 1000);
  CHECK(!ui.screenOn(1000) && !ui.render(c, 1000));
  ui.setPasskey(123456, 2000);
  CHECK(ui.screenOn(2000));  // while somebody pairs them on a table
  ui.setPasskey(-1, 3000);
  CHECK(!ui.screenOn(3000));
  ui.onMessage(screenOff(10), 3000);
  play(ui, c, 3000, 60000);
  ui.setWorn(true, 60000);
  CHECK(ui.screenOn(60000) && !ui.screenOn(71000));
}

static void looks() {
  Canvas clock, a, b;
  Ui ui = connected();
  play(ui, clock, 0, 500);
  ui.setLook(LookStep::Straight, 0.5f, 1000);
  play(ui, a, 1000, 1500);
  CHECK(!ui.render(a, 1500));
  ui.setLook(LookStep::Straight, 0.505f, 1500);
  CHECK(!ui.render(a, 1500));  // too little to see
  ui.setLook(LookStep::Up, 0.5f, 1600);
  play(ui, b, 1600, 2100);
  CHECK(!same(a, b) && !same(b, clock));
  ui.setLook(LookStep::Known, 0, 3000);
  play(ui, a, 3000, 5000);
  CHECK(!same(a, b) && !same(a, clock));
  play(ui, a, 5000, 6000);
  CHECK(same(a, clock));
}

static void steps() {
  Canvas clock, a, b;
  const auto draw = [](Canvas& c, uint32_t steps) {
    Ui ui = connected();
    ui.onMessage(Writer(Type::StepsToday).u32(steps).bytes(), 0);
    play(ui, c, 0, 400);
  };
  draw(clock, 0), draw(a, 6240), draw(b, 123456);
  CHECK(!same(a, clock) && !same(a, b));
  // They keep away from the time, and the rest stays where it is.
  for (int x = 0; x < kWidth; ++x) {
    for (int y = 17; y < 22; ++y) CHECK(!b.pixel(x, y));
    for (int y = 60; y < kHeight; ++y) CHECK(b.pixel(x, y) == clock.pixel(x, y));
  }
  // Nothing turns the screen on because somebody walks.
  Ui ui = connected();
  ui.onMessage(screenOff(10), 0);
  play(ui, a, 0, 11000);
  ui.onMessage(Writer(Type::StepsToday).u32(10).bytes(), 11000);
  CHECK(!ui.screenOn(11000));
}

// The screen does not go off while the assistant listens or thinks, or in the middle of a long answer.
static void longAnswer() {
  Ui busy = connected();
  busy.onMessage(screenOff(5), 0);
  busy.listen(true, 0);
  CHECK(busy.screenOn(20000));
  busy.onMessage(assistant(AssistantState::Thinking), 20000);
  CHECK(busy.screenOn(60000));
  busy.onMessage(assistant(AssistantState::Append, "Da."), 60000);
  busy.onMessage(assistant(AssistantState::Done), 60000);
  CHECK(busy.screenOn(64000) && !busy.screenOn(66000));

  Canvas c;
  Ui ui = connected();
  ui.onMessage(screenOff(5), 0);
  std::string words;
  for (int i = 0; i < 60; ++i) words += "reka ";
  ui.onMessage(assistant(AssistantState::Append, words), 0);
  ui.onMessage(mode(Mode::Assistant), 0);
  ui.onMessage(assistant(AssistantState::Append, words), 0);
  uint32_t now = 0;
  while (ui.screenOn(now)) ui.render(c, now), now += 33;
  bool end = false;
  for (int y = kHeight - 4; y < kHeight; ++y) end |= c.pixel(kWidth - 1, y) != 0 && c.pixel(kWidth - 1, 0) != c.pixel(kWidth - 1, y);
  CHECK(now > 15000 && end);
}

static void directions() {
  Canvas clock, a, b;
  Ui ui = connected();
  ui.onMessage(screenOff(10), 0);
  play(ui, clock, 0, 500);
  // It takes the place of the clock, and leaves it as it was.
  ui.onMessage(navigation("200 m", "Cara Dušana", 0), 1000);
  play(ui, a, 1000, 1500);
  CHECK(!same(a, clock) && !ui.render(a, 1500));
  // A new turn turns the screen on. Coming closer to it does not, until it is time.
  CHECK(ui.screenOn(10000) && !ui.screenOn(12000));
  ui.onMessage(navigation("150 m", "Cara Dušana", 25), 12000);
  CHECK(!ui.screenOn(12000));
  ui.onMessage(navigation("30 m", "Cara Dušana", 85, true), 20000);
  CHECK(ui.screenOn(39000) && !ui.screenOn(41000));  // nobody moves
  ui.onMessage(navigation("20 m", "Cara Dušana", 90, true), 45000);
  CHECK(ui.screenOn(46000));
  ui.onMessage(navigation("300 m", "Knez Mihailova", 0), 60000);
  CHECK(ui.screenOn(60000) && !ui.screenOn(71000));
  // The phone knows what comes after the clock, also when that shows a turn.
  ui.touch(72000);
  CHECK(!ui.tap(72000));

  // Captions only make way for a turn that is close, and a double tap brings them back.
  ui.onMessage(mode(Mode::Captions), 73000);
  ui.onMessage(caption(1, 1, "Dobro jutro"), 73000);
  play(ui, a, 73000, 73500);
  ui.onMessage(navigation("250 m", "Knez Mihailova", 10), 73500);
  play(ui, b, 73500, 74000);
  CHECK(same(a, b));
  ui.onMessage(navigation("30 m", "Knez Mihailova", 90, true), 74000);
  play(ui, b, 74000, 74500);
  CHECK(!same(a, b) && ui.tap(74500));
  play(ui, b, 74500, 75000);
  CHECK(same(a, b));
  ui.onMessage(navigation("10 m", "Knez Mihailova", 97, true), 75000);
  play(ui, b, 75000, 75500);
  CHECK(same(a, b));  // the same turn does not come back
  ui.onMessage(navigation("20 m", "Uzun Mirkova", 0, true, true), 76000);
  play(ui, b, 76000, 76500);
  CHECK(!same(a, b));
  // Neither does it cover what somebody opens in front of it.
  ui.onMessage(mode(Mode::Music), 76500);
  play(ui, a, 76500, 77000);
  CHECK(!same(a, b) && !ui.tap(77000));
  // Nothing covers the assistant while somebody talks to it.
  ui.onMessage(navigation("40 m", "Tadeuša Košćuška", 0, true), 77000);
  ui.listen(true, 77000);
  Ui told = connected();
  told.listen(true, 77000);
  play(ui, a, 77000, 77600), play(told, b, 77000, 77600);
  CHECK(same(a, b));
  ui.listen(false, 78000);
  ui.onMessage(noNavigation(), 78000);
  Ui later = connected();
  play(ui, a, 78000, 78500), play(later, b, 78000, 78500);
  CHECK(same(a, b));

  // Nothing runs into anything else, whatever the names and numbers are, with and without a timer.
  for (const char* distance : {"5 m", "850 m", "1,2 km", "12,5 km", "1.250 ft", "далеко"})
    for (const char* street : {"", "Cara Dušana", "Bulevar kralja Aleksandra", "Zadržite se u desnoj traci i nastavite ka Bulevaru despota Stefana", "Булевар краља Александра"})
      for (const uint32_t seconds : {0u, 300u, 36000u})
        for (const int side : {0, 16, 24}) {
          Ui way = connected();
          way.onMessage(timer(seconds), 0);
          way.onMessage(navigation(distance, street, 50, false, false, side, "1 h 25 min\n12,5 km\n10:45 PM"), 0);
          play(way, a, 0, 400);
          for (int y = 0; y < kHeight; ++y) {
            CHECK(!a.pixel(0, y) && !a.pixel(kWidth - 1, y));
            if (side && y < 56) for (int x = 52; x < 58; ++x) CHECK(!a.pixel(x, y));
          }
          for (int x = 0; x < kWidth; ++x) CHECK(!a.pixel(x, 76));
          const int badge = seconds ? kSmall.width(seconds == 300 ? U"5:00" : U"10:00:00") + 16 : 0, left = (kWidth - badge) / 2;
          for (int y = 61; badge && y < 76; ++y)
            for (int i = 0; i < 2; ++i) CHECK(!a.pixel(left - 1 - i, y) && !a.pixel(left + badge + i, y));
        }
  // A long instruction shows all of its rows, one after the other, and keeps to its place. A short one rests.
  for (const char* distance : {"850 m", ""}) {
    Ui way = connected();
    way.onMessage(navigation(distance, "At the roundabout, take the 2nd exit onto Bul. Oslobođenja", 50), 0);
    play(way, a, 0, 1500);
    Canvas first = a;
    int changes = 0;
    for (uint32_t t = 1500; t < 12000; t += 25) {
      b = a;
      if (way.render(a, t) && !same(a, b)) ++changes;
      for (int y = 0; y < 60; ++y) CHECK(!a.pixel(53, y) && !a.pixel(kWidth - 1, y));
      for (int x = 0; x < kWidth; ++x)
        for (int y = 60; y < kHeight; ++y) CHECK(a.pixel(x, y) == first.pixel(x, y));
    }
    CHECK(changes > 10 && changes < 100);
    way.onMessage(navigation(distance, "Cara Dušana", 60), 12000);
    play(way, a, 12000, 12500);
    CHECK(!way.render(a, 20000));
  }
  // Some apps only give the arrow.
  Ui bare = connected();
  bare.onMessage(navigation("", "", 0, false, false, 24, "21:45"), 0);
  play(bare, a, 0, 400);
  bool middle = false;
  for (int y = 0; y < 54; ++y) {
    middle |= a.pixel(kWidth / 2, y) != 0;
    CHECK(!a.pixel(40, y));
  }
  CHECK(middle);
  bare.setConnected(false, 1000);
  bare.setConnected(true, 1000);
  bare.onMessage(time(kUtc, 60), 0);
  play(bare, a, 1000, 1500);
  CHECK(same(a, clock));
}

// Broken input must never crash or draw outside the canvas.
static void noise() {
  Canvas c;
  Ui ui = connected();
  uint32_t seed = 1, now = 0;
  const auto next = [&] { return seed = seed * 1664525u + 1013904223u, seed >> 16; };
  static const uint8_t kTypes[] = {0x02, 0x03, 0x04, 0x10, 0x11, 0x12, 0x13, 0x14, 0x15, 0x16, 0x17};
  for (int i = 0; i < 20000; ++i) {
    Bytes message{kTypes[next() % sizeof kTypes]};
    for (uint32_t n = next() % (i % 10 ? 40 : 1000); n > 0; --n) message.push_back(next() % 3 ? next() % 8 : next());
    ui.onMessage(message, now);
    if (next() % 9 == 0) ui.tap(now);
    if (next() % 9 == 0 && ui.asking()) ui.answer(next() % 2, now);
    now += next() % 700;
    ui.render(c, now);
  }
}

struct Recorder {
  std::ofstream out;
  Canvas canvas;
  uint32_t now = 0;
  void frame() { out.write(reinterpret_cast<const char*>(canvas.data()), sizeof(uint16_t) * kWidth * kHeight); }
  void run(Ui& ui, uint32_t ms) {
    for (uint32_t end = now + ms; now < end; now += 50) ui.render(canvas, now), frame();
  }
  void still(Ui ui, uint32_t at = 600) {
    for (uint32_t t = 0; t <= at; t += 33) ui.render(canvas, t);
    ui.render(canvas, at);
    frame();
  }
};

static void stills(const std::string& path) {
  Recorder r{std::ofstream(path + "/stills.raw", std::ios::binary), {}, 0};
  Ui ui;
  ui.onMessage(serbian(), 0);
  r.still(ui);
  ui.setPasskey(428193, 0);
  r.still(ui);
  ui = connected(), ui.onMessage(serbian(), 0);
  r.still(ui);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.onMessage(Writer(Type::Timer).u32(300).text("Čaj").bytes(), 0);
  r.still(ui, 94000);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.onMessage(Writer(Type::Timer).u32(1).text("Čaj je gotov").bytes(), 0);
  r.still(ui, 1500);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.onMessage(mode(Mode::Captions), 0);
  r.still(ui, 1300);
  ui.onMessage(caption(1, 1, "Žao mi je što kasnim, đak je čekao ispred škole."), 0);
  ui.onMessage(caption(2, 0, "Hoćemo li da krenemo"), 0);
  r.still(ui, 2000);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.onMessage(mode(Mode::Captions), 0);
  ui.onMessage(caption(1, 1, "Nice to meet you."), 0);
  ui.onMessage(caption(2, 3, "Драго ми је што смо се упознали."), 0);
  r.still(ui);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.onMessage(mode(Mode::Assistant), 0);
  ui.onMessage(assistant(AssistantState::Thinking), 0);
  r.still(ui, 850);
  ui.onMessage(assistant(AssistantState::Append, "Beograd ima oko 1,7 miliona stanovnika i leži na ušću Save u Dunav. To je glavni i najveći grad Srbije."), 0);
  r.still(ui, 4200);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.onMessage(notification("Viber", "Nikola Ranđelović", "Stižem za 5 minuta 🙂 Čekaj me ispred ulaza, nosim kafu."), 0);
  r.still(ui, 1300);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.onMessage(mode(Mode::Music), 0);
  ui.onMessage(music(true, "The Weeknd", "Blinding Lights"), 0);
  r.still(ui, 700);
  ui.onMessage(music(false, "The Weeknd", "Save Your Tears"), 0);
  r.still(ui, 700);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.onMessage(Writer(Type::Timer).u32(300).text("").bytes(), 0);
  ui.onMessage(mode(Mode::Captions), 0);
  ui.onMessage(caption(1, 1, "Vidimo se za pet minuta kod fontane."), 0);
  r.still(ui, 47000);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.onMessage(question(10, "Pozvati Luku Rakića?"), 0);
  r.still(ui, 4000);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.setLook(LookStep::Up, 0.6f, 0);
  r.still(ui);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.onMessage(Writer(Type::StepsToday).u32(6240).bytes(), 0);
  r.still(ui);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.onMessage(navigation("120 m", "Cara Dušana", 40), 0);
  r.still(ui);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.onMessage(navigation("1,2 km", "Bulevar kralja Aleksandra", 0, false, true), 0);
  r.still(ui);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.onMessage(navigation("", "Na kružnom toku izađite na 2. izlaz u Bulevar oslobođenja", 100, true, true), 0);
  r.still(ui, 850);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.setUpdate(42, 0);
  r.still(ui);
  ui = connected(), ui.onMessage(serbian(), 0);
  ui.setBattery(12);
  ui.setConnected(false, 0);
  r.still(ui);
}

static void movie(const std::string& path) {
  Recorder r{std::ofstream(path + "/movie.raw", std::ios::binary), {}, 0};
  Ui ui;
  ui.onMessage(serbian(), 0);
  r.run(ui, 1200);
  ui.setConnected(true, r.now);
  ui.onMessage(time(kUtc, 60), r.now);
  ui.setBattery(76);
  r.run(ui, 1500);
  ui.onMessage(notification("Viber", "Nikola Ranđelović", "Stižem za 5 minuta 🙂 Čekaj me ispred ulaza, nosim kafu."), r.now);
  r.run(ui, 6500);
  for (int meters = 70; meters >= 0; meters -= 10) {
    ui.onMessage(navigation((std::to_string(meters) + " m").c_str(), "Knez Mihailova", 100 - meters / 2, meters <= 30, true), r.now);
    r.run(ui, 500);
  }
  ui.onMessage(navigation("350 m", "Kalemegdan", 0, false, false, 24, "5 min\n350 m\n21:45"), r.now);
  r.run(ui, 2000);
  ui.onMessage(noNavigation(), r.now);
  ui.onMessage(mode(Mode::Captions), r.now);
  r.run(ui, 1500);
  const char* spoken[] = {"Nice", "Nice to meet", "Nice to meet you."};
  for (int i = 0; i < 3; ++i) ui.onMessage(caption(1, i == 2, spoken[i]), r.now), r.run(ui, 400);
  ui.onMessage(caption(1, 3, "Drago mi je što smo se upoznali."), r.now);
  r.run(ui, 1500);
  const char* more[] = {"Shall we", "Shall we get some", "Shall we get some coffee?"};
  for (int i = 0; i < 3; ++i) ui.onMessage(caption(3, i == 2, more[i]), r.now), r.run(ui, 400);
  ui.onMessage(caption(3, 3, "Hoćemo li na kafu?"), r.now);
  r.run(ui, 2000);
  ui.listen(true, r.now);
  r.run(ui, 1800);
  ui.onMessage(assistant(AssistantState::Thinking), r.now);
  r.run(ui, 1500);
  for (const char* part : {"Beograd ima oko ", "1,7 miliona ", "stanovnika i leži ", "na ušću Save u ", "Dunav. To je ", "glavni i najveći ", "grad Srbije."})
    ui.onMessage(assistant(AssistantState::Append, part), r.now), r.run(ui, 250);
  r.run(ui, 4500);
  ui.onMessage(mode(Mode::Music), r.now);
  ui.onMessage(music(true, "The Weeknd", "Blinding Lights"), r.now);
  r.run(ui, 7000);
}

int main(int argc, char** argv) {
  text();
  redraws();
  behaviour();
  wakeWord();
  newProgram();
  questions();
  taps();
  worn();
  looks();
  steps();
  longAnswer();
  directions();
  noise();
  if (argc > 1) stills(argv[1]), movie(argv[1]);
  std::puts(failures ? "FAILED" : "OK");
  return failures ? 1 : 0;
}
