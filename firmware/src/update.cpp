#include "update.h"

#include <esp_app_desc.h>
#include <esp_ota_ops.h>

#include <cstring>

// Arduino would otherwise accept a new program as soon as it starts.
extern "C" bool verifyRollbackLater() { return true; }

namespace update {

namespace {

constexpr uint32_t kTellEvery = 4096;

const esp_partition_t* target = nullptr;
esp_ota_handle_t handle = 0;
State now = State::Failed;
uint32_t size = 0, next = 0, told = 0;

bool fail() {
  cancel();
  now = State::Failed;
  return true;
}

}  // namespace

State begin(uint32_t bytes) {
  cancel();
  now = State::Failed;
  const esp_partition_t* const partition = esp_ota_get_next_update_partition(nullptr);
  if (!partition || bytes == 0 || bytes > partition->size) return now;
  if (esp_ota_begin(partition, OTA_WITH_SEQUENTIAL_WRITES, &handle) != ESP_OK) return now;
  target = partition, size = bytes, next = told = 0;
  return now = State::Receiving;
}

bool write(const std::vector<uint8_t>& packet) {
  if (!target || packet.size() <= 4) return false;
  const uint32_t offset = packet[0] | packet[1] << 8 | packet[2] << 16 | static_cast<uint32_t>(packet[3]) << 24;
  const uint32_t length = packet.size() - 4;
  // After a lost packet the phone starts again from the last offset it was told.
  if (offset > next || offset + length <= next) return false;
  const uint32_t skip = next - offset;
  if (offset + length > size || esp_ota_write(handle, packet.data() + 4 + skip, length - skip) != ESP_OK) return fail();
  next = offset + length;
  if (next == size) {
    const esp_partition_t* const partition = target;
    target = nullptr;  // esp_ota_end frees the handle in any case
    const bool good = esp_ota_end(handle) == ESP_OK && esp_ota_set_boot_partition(partition) == ESP_OK;
    now = good ? State::Done : State::Failed;
    return true;
  }
  if (next - told < kTellEvery) return false;
  told = next;
  return true;
}

void cancel() {
  if (target) esp_ota_abort(handle);
  target = nullptr;
}

bool active() { return target; }
State state() { return now; }
uint32_t received() { return next; }
int percent() { return size ? static_cast<int>(static_cast<uint64_t>(next) * 100 / size) : 0; }

void keepThisProgram() { esp_ota_mark_app_valid_cancel_rollback(); }

uint32_t buildId() {
  uint32_t id;
  std::memcpy(&id, esp_app_get_description()->app_elf_sha256, sizeof id);
  return id;
}

}  // namespace update
