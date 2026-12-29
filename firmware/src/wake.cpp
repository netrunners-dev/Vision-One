#ifdef VO_WAKE_WORDS
#include "wake.h"

#include <esp_wn_iface.h>
#include <esp_wn_models.h>
#include <model_path.h>

// The models are a part of the program, so they are always there and come along with every update.
asm(R"(
  .pushsection .rodata.wake_words, "a"
  .balign 16
  .global wake_words
wake_words:
  .incbin ")" VO_WAKE_WORDS R"("
  .popsection
)");
extern "C" const uint8_t wake_words[];

namespace wake {

namespace {

const esp_wn_iface_t* net = nullptr;
model_iface_data_t* model = nullptr;
int tried = -1;

srmodel_list_t* models() {
  static srmodel_list_t* const list = srmodel_load(wake_words);
  return list;
}

}  // namespace

std::string words() {
  std::string out;
  for (int i = 0; i < models()->num; ++i) {
    char* const word = esp_srmodel_get_wake_words(models(), models()->model_name[i]);
    if (i) out += '\n';
    for (const char* c = word ? word : ""; *c; ++c) *c == ',' ? out += ", " : out += *c;
    free(word);
  }
  return out;
}

bool listenFor(uint8_t word) {
  if (word >= models()->num) word = 0;
  if (word != tried) {
    if (model) net->destroy(model);
    char* const name = models()->model_name[word];
    net = esp_wn_handle_from_name(name);
    model = net ? net->create(name, DET_MODE_95) : nullptr;
    tried = word;
  }
  return model;
}

size_t chunk() { return model ? net->get_samp_chunksize(model) : 512; }

// Never call net->clean(). In esp-sr 2.6.2 it reads past the end of an array with these models, and crashes.
bool heard(int16_t* samples) { return model && net->detect(model, samples) == WAKENET_DETECTED; }

}  // namespace wake
#endif
