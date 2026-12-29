#include "voice.h"

#include "config.h"

#ifdef VO_WAKE_WORDS
#include <Arduino.h>
#include <ESP_I2S.h>

#include <algorithm>
#include <atomic>
#include <vector>

#include "ble.h"
#include "sound.h"
#include "wake.h"

namespace voice {

namespace {

constexpr uint32_t kNoAnswerMs = 8000;   // the phone has this long to take over after the wake word
constexpr size_t kMaxSamples = 480;      // 30 ms, fills a packet at the usual size

I2SClass i2s;
const config::Mic* mic = nullptr;  // the one that was found
TaskHandle_t task = nullptr;
std::atomic<uint8_t> flags{0}, word{0};
std::atomic<Event> event{Event::None};

bool open() {
  bool good;
  if (mic->kind == config::Mic::Pdm) {
    i2s.setPinsPdmRx(mic->clock, mic->data);
    good = i2s.begin(I2S_MODE_PDM_RX, vo::kSoundRate, I2S_DATA_BIT_WIDTH_16BIT, I2S_SLOT_MODE_MONO);
  } else {
    i2s.setPins(mic->clock, mic->select, -1, mic->data);
    good = i2s.begin(I2S_MODE_STD, vo::kSoundRate, I2S_DATA_BIT_WIDTH_32BIT, I2S_SLOT_MODE_MONO, I2S_STD_SLOT_LEFT) &&
           i2s.configureRX(vo::kSoundRate, I2S_DATA_BIT_WIDTH_32BIT, I2S_SLOT_MODE_MONO, I2S_RX_TRANSFORM_32_TO_16, I2S_STD_SLOT_LEFT);
  }
  gpio_set_pull_mode(static_cast<gpio_num_t>(mic->data), GPIO_PULLDOWN_ONLY);
  return good;
}

bool read(std::vector<int16_t>& samples) {
  const size_t bytes = samples.size() * sizeof(int16_t);
  return i2s.readBytes(reinterpret_cast<char*>(samples.data()), bytes) == bytes;
}

// Digital microphones have an offset and are quiet.
void clean(std::vector<int16_t>& samples) {
  static float before = 0, out = 0;
  for (int16_t& sample : samples) {
    out = 0.98f * out + sample - before;
    before = sample;
    sample = std::clamp<float>(out * config::kMicGain, INT16_MIN, INT16_MAX);
  }
}

// A real microphone always has some noise. A pin with nothing on it reads the same value all the time.
bool isAlive() {
  std::vector<int16_t> samples(vo::kSoundRate / 10);
  bool alive = false;
  for (int i = 0; i < 3 && read(samples); ++i) {
    const auto [low, high] = std::minmax_element(samples.begin(), samples.end());
    alive = *low != *high;  // the last one counts, the first ones are unsettled
  }
  return alive;
}

const config::Mic* find() {
  for (const config::Mic& each : config::kMics) {
    mic = &each;
    const bool good = open() && isAlive();
    i2s.end();
    if (good) return mic;
  }
  return nullptr;
}

void run(void*) {
  std::vector<int16_t> samples, waiting;
  vo::SoundEncoder encoder;
  bool running = false, sending = false;
  uint32_t heardAt = 0;  // 0 when the phone is in charge
  for (;;) {
    const uint8_t wanted = flags;
    if (heardAt && wanted & kSend) heardAt = 0;
    if (heardAt && millis() - heardAt > kNoAnswerMs) heardAt = 0, event = Event::NoAnswer;
    if (!wanted && !heardAt) {
      if (running) i2s.end(), setCpuFrequencyMhz(80);
      running = false;
      ulTaskNotifyTake(pdTRUE, portMAX_DELAY);
      continue;
    }
    if (!running) {
      setCpuFrequencyMhz(160);
      if (!(running = open())) {
        delay(1000);
        continue;
      }
    }

    const bool listens = wanted & kWake && !heardAt && wake::listenFor(word);
    samples.resize(wake::chunk());
    if (!read(samples)) continue;
    clean(samples);

    if (listens && wake::heard(samples.data())) {
      event = Event::Heard;
      heardAt = std::max<uint32_t>(1, millis());
      continue;  // this piece is still the wake word
    }
    if (!(wanted & kSend) && !heardAt) {
      sending = false;
      continue;
    }
    if (!sending) sending = true, encoder.reset(), waiting.clear();
    waiting.insert(waiting.end(), samples.begin(), samples.end());
    const size_t size = std::min(kMaxSamples, (ble::packetSize() - vo::kSoundHeader) * 2);
    size_t at = 0;
    for (; waiting.size() - at >= size; at += size) ble::sendSound(encoder.encode(waiting.data() + at, size));
    waiting.erase(waiting.begin(), waiting.begin() + at);
  }
}

}  // namespace

void begin() {
  if (!psramFound() || !(mic = find())) return;
  xTaskCreatePinnedToCore(run, "voice", 8192, nullptr, 5, &task, 0);
}

bool available() { return mic; }

std::string wakeWords() { return mic ? wake::words() : ""; }

void set(uint8_t newFlags, uint8_t newWord) {
  if (!mic) return;
  word = newWord;
  flags = newFlags;
  xTaskNotifyGive(task);
}

Event poll() { return event.exchange(Event::None); }

}  // namespace voice

#else

namespace voice {

void begin() {}
bool available() { return false; }
std::string wakeWords() { return {}; }
void set(uint8_t, uint8_t) {}
Event poll() { return Event::None; }

}  // namespace voice
#endif
