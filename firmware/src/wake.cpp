#ifdef VO_WAKE_WORDS
#include "wake.h"

#include <esp32-hal-psram.h>
#include <esp_wn_iface.h>
#include <esp_wn_models.h>
#include <model_path.h>

#include <memory>

#include "hearing.h"

// The models are a part of the program, so they are always there and come along with every update.
asm(R"(
  .pushsection .rodata.wake_words, "a"
  .balign 16
  .global hey_vision, wake_words
hey_vision:
  .incbin ")" VO_HEY_VISION R"("
  .balign 16
wake_words:
  .incbin ")" VO_WAKE_WORDS R"("
  .popsection
)");
extern "C" const uint8_t hey_vision[], wake_words[];

namespace wake {

namespace {

std::unique_ptr<vo::WakeWord> own;  // "Hey, Vision", which is ours
const esp_wn_iface_t* net = nullptr;  // one of Espressif, which needs PSRAM
model_iface_data_t* model = nullptr;
int tried = -1;

srmodel_list_t* models() {
  static srmodel_list_t* const list = srmodel_load(wake_words);
  return list;
}

}  // namespace

std::string words() {
  std::string out = "Hey, Vision";
  for (int i = 0; psramFound() && i < models()->num; ++i) {
    char* const word = esp_srmodel_get_wake_words(models(), models()->model_name[i]);
    out += '\n';
    for (const char* c = word ? word : ""; *c; ++c) *c == ',' ? out += ", " : out += *c;
    free(word);
  }
  return out;
}

bool listenFor(uint8_t word) {
  if (word > models()->num || !psramFound()) word = 0;
  if (word != tried) {
    if (model) net->destroy(model), model = nullptr;
    own.reset();
    if (word == 0) {
      own = std::make_unique<vo::WakeWord>(hey_vision);
    } else {
      char* const name = models()->model_name[word - 1];
      net = esp_wn_handle_from_name(name);
      model = net ? net->create(name, DET_MODE_95) : nullptr;
    }
    tried = word;
  }
  return own || model;
}

size_t chunk() { return model ? net->get_samp_chunksize(model) : vo::WakeWord::kSamples; }

// Never call net->clean(). In esp-sr 2.6.2 it reads past the end of an array with these models, and crashes.
bool heard(int16_t* samples) { return own ? own->heard(samples) : model && net->detect(model, samples) == WAKENET_DETECTED; }

}  // namespace wake
#endif
