#pragma once

#include <atomic>
#include <filesystem>
#include <memory>
#include <mutex>
#include <vector>

#include <gst/gst.h>

#include "file/FileCleaner.h"
#include "media/MediaFile.h"

namespace sukut::media {

// What the preview's filter element shares with the page.
struct FilterState {
  std::filesystem::path engine;
  std::mutex mix_lock;
  FileMix mix;
  std::atomic<bool> original{false};
};

// A GStreamer element that filters 48 kHz stereo. Each 32-bit output sample
// carries the original in its upper and the filtered sound in its lower half;
// ChooseSound keeps the wanted one just before the speaker.
GstElement* NewFilterElement(std::shared_ptr<FilterState> state);
void ChooseSound(GstPad* pad, std::shared_ptr<FilterState> state);

}  // namespace sukut::media
