// Host tests for the glasses UI, and a renderer for docs/images/glasses-ui.png.
#include <cstdio>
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

static std::vector<uint8_t> time(uint32_t utc, int16_t offset) { return Writer(Type::Time).u32(utc).u16(offset).u8(1).bytes(); }
static std::vector<uint8_t> mode(Mode m) { return Writer(Type::Mode).u8(static_cast<uint8_t>(m)).bytes(); }
static std::vector<uint8_t> caption(uint16_t id, uint8_t flags, const char* text) {
  return Writer(Type::Caption).u16(id).u8(flags).text(text).bytes();
}
static std::vector<uint8_t> assistant(AssistantState s, const std::string& text = "") {
  return Writer(Type::Assistant).u8(static_cast<uint8_t>(s)).text(text).bytes();
}
static std::vector<uint8_t> notification(const char* app, const char* title, const char* body) {
  return Writer(Type::Notification).u8(6).str8(app).str8(title).text(body).bytes();
}

constexpr uint32_t kUtc = 1798575420;  // 2026-12-29 20:17:00 UTC

static Ui connected() {
  Ui ui;
  ui.setConnected(true, 0);
  ui.onMessage(time(kUtc, 60), 0);
  ui.setBattery(76);
  return ui;
}

static void text() {
  CHECK(displayText("  Zdravo 🙂 \n svete\t") == U"Zdravo svete");
  CHECK(displayText("a\xFF") == U"a\uFFFD");
  const auto rows = wrap(U"Beograd je glavni grad Srbije", 16);
  CHECK(rows.size() == 3 && rows[0] == U"Beograd je" && rows[1] == U"glavni grad" && rows[2] == U"Srbije");
  const auto exact = wrap(U"1234567890123456 abc", 16);
  CHECK(exact.size() == 2 && exact[0] == U"1234567890123456" && exact[1] == U"abc");
  const auto longWord = wrap(U"aaaaaaaaaaaaaaaaaaaa b", 16);
  CHECK(longWord.size() == 2 && longWord[0].size() == 16 && longWord[1] == U"aaaa b");
  CHECK(wrap(U"", 16).empty() && wrap(U"   ", 16).empty());
}

static void redraws() {
  Canvas c;
  Ui ui = connected();
  CHECK(ui.render(c, 0) && !ui.render(c, 10));
  // The clock only redraws when the minute changes.
  CHECK(!ui.render(c, 59000) && ui.render(c, 60000) && !ui.render(c, 60050));
  // The same holds across a wrap of the millisecond counter.
  Ui late;
  const uint32_t start = 0xFFFFFFFFu - 29999;
  late.setConnected(true, start);
  late.onMessage(time(kUtc, 0), start);
  CHECK(late.render(c, start) && !late.render(c, start + 100) && !late.render(c, 20000) && late.render(c, 30000));
  // Bad messages change nothing.
  CHECK(!ui.render(c, 60100));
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
  ui.render(a, 0);
  ui.onMessage(notification("Viber", "Luka", "Stižem"), 100);
  CHECK(ui.render(b, 100) && std::memcmp(a.data(), b.data(), sizeof(uint16_t) * kWidth * kHeight) != 0);
  CHECK(!ui.render(b, 5000) && ui.render(b, 6100));
  CHECK(std::memcmp(a.data(), b.data(), sizeof(uint16_t) * kWidth * kHeight) == 0);
  // A long answer scrolls to its end and then stops redrawing.
  Ui talk = connected();
  talk.onMessage(mode(Mode::Assistant), 0);
  std::string answer;
  for (int i = 0; i < 40; ++i) answer += "reka ";
  talk.onMessage(assistant(AssistantState::Append, answer), 0);
  talk.render(a, 0);
  uint32_t last = 0;
  for (uint32_t t = 50; t < 60000; t += 50)
    if (talk.render(b, t)) last = t;
  CHECK(last > 15000 && last < 25000);
  // The screen turns off when idle and back on when something arrives.
  Ui idle = connected();
  idle.onMessage(Writer(Type::Display).u8(80).u8(30).u8(1).bytes(), 0);
  CHECK(idle.brightness() == 80 && idle.mirror() && !idle.rotated());
  CHECK(idle.screenOn(29000) && !idle.screenOn(31000));
  idle.onMessage(notification("Viber", "Luka", "Hej"), 40000);
  CHECK(idle.screenOn(40000));
  // A finished timer shows even with the screen off, then goes away.
  Ui timer = connected();
  timer.onMessage(Writer(Type::Display).u8(80).u8(5).u8(0).bytes(), 0);
  timer.onMessage(Writer(Type::Timer).u32(60).text("Čaj").bytes(), 0);
  timer.render(a, 30000);
  CHECK(!timer.screenOn(30000));
  timer.render(a, 60000);
  CHECK(timer.screenOn(60000));
  timer.render(a, 68000);
  CHECK(!timer.screenOn(74000));
  // Losing the phone goes back to the clock and forgets what was on screen.
  ui.setConnected(false, 7000);
  ui.render(a, 7000);
  Ui fresh;
  fresh.setBattery(76);
  fresh.onMessage(time(kUtc, 60), 0);
  fresh.setConnected(false, 7000);
  fresh.render(b, 7000);
  CHECK(std::memcmp(a.data(), b.data(), sizeof(uint16_t) * kWidth * kHeight) == 0);
}

static void preview(const char* path) {
  std::ofstream out(path, std::ios::binary);
  const auto shot = [&](Ui& ui, uint32_t now) {
    Canvas c;
    ui.render(c, now);
    out.write(reinterpret_cast<const char*>(c.data()), sizeof(uint16_t) * kWidth * kHeight);
  };
  Ui pair;
  pair.setPasskey(428193, 0);
  shot(pair, 0);
  Ui clock = connected();
  shot(clock, 0);
  Ui timer = connected();
  timer.onMessage(Writer(Type::Timer).u32(272).text("Čaj").bytes(), 0);
  shot(timer, 0);
  Ui captions = connected();
  captions.onMessage(mode(Mode::Captions), 0);
  captions.onMessage(caption(1, 1, "Žao mi je što kasnim, đak je čekao."), 0);
  captions.onMessage(caption(2, 0, "Hoćemo li"), 0);
  shot(captions, 0);
  Ui translated = connected();
  translated.onMessage(mode(Mode::Captions), 0);
  translated.onMessage(caption(1, 1, "Nice to meet you."), 0);
  translated.onMessage(caption(2, 3, "Драго ми је што смо се упознали."), 0);
  shot(translated, 0);
  Ui thinking = connected();
  thinking.onMessage(mode(Mode::Assistant), 0);
  thinking.onMessage(assistant(AssistantState::Thinking), 0);
  shot(thinking, 900);
  Ui answer = connected();
  answer.onMessage(mode(Mode::Assistant), 0);
  answer.onMessage(assistant(AssistantState::Append, "Beograd ima oko 1,7 miliona stanovnika i leži na ušću Save u Dunav."), 0);
  shot(answer, 0);
  Ui note = connected();
  note.onMessage(notification("Viber", "Ana", "Stižem za 5 minuta 🙂 Čekaj me ispred ulaza, nosim kafu."), 0);
  shot(note, 0);
  Ui music = connected();
  music.onMessage(mode(Mode::Music), 0);
  music.onMessage(Writer(Type::Music).u8(1).u16(83).u16(200).str8("The Weeknd").text("Blinding Lights").bytes(), 0);
  shot(music, 0);
}

int main(int argc, char** argv) {
  text();
  redraws();
  behaviour();
  if (argc > 1) preview(argv[1]);
  std::puts(failures ? "FAILED" : "OK");
  return failures ? 1 : 0;
}
