// Host tests for the protocol library. Run with firmware/test/host/run.sh.
#include <cmath>
#include <cstdio>
#include <fstream>
#include <sstream>

#include "protocol.h"
#include "sound.h"

using Bytes = std::vector<uint8_t>;

static int failures = 0;
#define CHECK(cond)                                              \
  do {                                                           \
    if (!(cond)) {                                               \
      std::printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #cond); \
      ++failures;                                                \
    }                                                            \
  } while (0)

static Bytes hex(const std::string& s) {
  Bytes out;
  for (size_t i = 0; i + 1 < s.size(); i += 2) out.push_back(std::stoi(s.substr(i, 2), nullptr, 16));
  return out;
}

static void vectors(const char* path) {
  std::ifstream in(path);
  CHECK(in.good());
  std::string line;
  int count = 0;
  while (std::getline(in, line)) {
    if (!line.empty() && line.back() == '\r') line.pop_back();
    if (line.empty() || line[0] == '#') continue;
    std::istringstream row(line);
    std::string name, message, frame;
    size_t maxFrame = 0;
    row >> name >> maxFrame >> message;
    std::vector<Bytes> expected;
    while (row >> frame) expected.push_back(hex(frame));

    std::vector<Bytes> sent;
    vo::Framer framer;
    CHECK(framer.send(hex(message), maxFrame, [&](const uint8_t* d, size_t n) {
      sent.emplace_back(d, d + n);
      return true;
    }));
    if (sent != expected) std::printf("vector %s: frames differ\n", name.c_str());
    CHECK(sent == expected);

    vo::Assembler assembler;
    for (size_t i = 0; i < expected.size(); ++i)
      CHECK(assembler.feed(expected[i].data(), expected[i].size()) == (i + 1 == expected.size()));
    CHECK(assembler.message() == hex(message));
    ++count;
  }
  CHECK(count >= 8);
  std::printf("%d vectors\n", count);
}

static bool feed(vo::Assembler& a, const Bytes& f) { return a.feed(f.data(), f.size()); }

static void assembler() {
  vo::Assembler a;
  // A lost frame drops the message, and the next first frame recovers.
  CHECK(!feed(a, {1, 0, 0x10, 'a'}));
  CHECK(!feed(a, {2, 2, 'c'}));
  CHECK(feed(a, {3, 3, 0x03, 1}));
  CHECK((a.message() == Bytes{0x03, 1}));
  // A new first frame replaces an unfinished message.
  CHECK(!feed(a, {1, 4, 0x10, 'a'}));
  CHECK(feed(a, {3, 5, 0x03, 2}));
  CHECK((a.message() == Bytes{0x03, 2}));
  // Sequence numbers wrap.
  a.reset();
  CHECK(!feed(a, {1, 255, 0x10}));
  CHECK(feed(a, {2, 0, 'z'}));
  CHECK((a.message() == Bytes{0x10, 'z'}));
  // Middle frames without a start, short frames and empty messages are ignored.
  a.reset();
  CHECK(!feed(a, {0, 0, 1}));
  CHECK(!feed(a, {2, 1, 1}));
  CHECK(!feed(a, {3}));
  CHECK(!feed(a, {3, 2}));
  // Oversized messages are dropped.
  a.reset();
  Bytes big(vo::kMaxMessage + 3, 7);
  big[0] = 3, big[1] = 0;
  CHECK(!feed(a, big));
  big.pop_back();
  big[1] = 1;
  CHECK(feed(a, big));
}

static void reader() {
  const Bytes b = {2, 0x34, 0x12, 0x78, 0x56, 0x34, 0x12, 3, 'a', 'b', 'c', 'd', 'e'};
  vo::Reader r(b.data(), b.size());
  CHECK(r.u8() == 2 && r.u16() == 0x1234 && r.u32() == 0x12345678);
  CHECK(r.str8() == "abc" && r.text() == "de" && r.ok());
  CHECK(r.u8() == 0 && !r.ok());
  const Bytes bad = {5, 'a'};
  vo::Reader s(bad.data(), bad.size());
  CHECK(s.str8().empty() && !s.ok() && s.text().empty());
}

static void utf8() {
  const std::string s = "čЖ€😀a";
  size_t pos = 0;
  CHECK(vo::utf8Next(s, pos) == 0x10D);
  CHECK(vo::utf8Next(s, pos) == 0x416);
  CHECK(vo::utf8Next(s, pos) == 0x20AC);
  CHECK(vo::utf8Next(s, pos) == 0x1F600);
  CHECK(vo::utf8Next(s, pos) == 'a' && pos == s.size());
  CHECK(vo::utf8Prefix("ačb", 2) == "a" && vo::utf8Prefix("ačb", 3) == "ač" && vo::utf8Prefix("ab", 9) == "ab");
  for (const std::string bad : {"\xC4", "\xC4z", "\x80", "\xC0\x80", "\xED\xA0\x80", "\xFF"}) {
    pos = 0;
    CHECK(vo::utf8Next(bad, pos) == 0xFFFD && pos == 1);
  }
  vo::Writer w(vo::Type::Caption);
  w.str8(std::string(254, 'x') + "č");
  CHECK(w.bytes()[1] == 254 && w.bytes().size() == 256);
  w.text(std::string(5000, 'y'));
  CHECK(w.bytes().size() == vo::kMaxMessage);
}

static void sound(const char* path) {
  std::ifstream in(path);
  CHECK(in.good());
  vo::SoundEncoder encoder;
  std::string line;
  int count = 0;
  while (std::getline(in, line)) {
    if (line.empty() || line[0] == '#') continue;
    std::istringstream row(line);
    std::string pcm, packet;
    row >> pcm >> packet;
    const Bytes bytes = hex(pcm);
    std::vector<int16_t> samples;
    for (size_t i = 0; i < bytes.size(); i += 2) samples.push_back(static_cast<int16_t>(bytes[i] | bytes[i + 1] << 8));
    CHECK(encoder.encode(samples.data(), samples.size()) == hex(packet));
    CHECK(vo::decodeSound(hex(packet)).size() == samples.size());
    ++count;
  }
  CHECK(count == 4);
  CHECK(vo::decodeSound({0, 0, 0}).empty() && vo::decodeSound({0, 0, 0, 89, 1}).empty());

  // Speech-like sound comes back at least 20 dB above the error.
  encoder.reset();
  double signal = 0, error = 0;
  for (int packet = 0; packet < 33; ++packet) {
    int16_t samples[480];
    for (int i = 0; i < 480; ++i) {
      const double t = (packet * 480 + i) / 16000.0;
      samples[i] = static_cast<int16_t>((3000 * std::sin(t * 6.283 * 180) + 1500 * std::sin(t * 6.283 * 950) + 400 * std::sin(t * 6.283 * 2600)) * std::sin(t * 9));
    }
    const std::vector<int16_t> back = vo::decodeSound(encoder.encode(samples, 480));
    for (int i = 0; i < 480; ++i) signal += double(samples[i]) * samples[i], error += std::pow(samples[i] - back[i], 2);
  }
  CHECK(10 * std::log10(signal / error) > 20);
}

int main(int argc, char** argv) {
  vectors(argc > 1 ? argv[1] : "docs/protocol-vectors.txt");
  sound(argc > 2 ? argv[2] : "docs/sound-vectors.txt");
  assembler();
  reader();
  utf8();
  std::puts(failures ? "FAILED" : "OK");
  return failures ? 1 : 0;
}
