#pragma once

#include <array>
#include <cstdint>
#include <filesystem>
#include <span>
#include <vector>

#include "dsp/AudioLevel.h"
#include "dsp/StreamingDsp.h"

namespace cleanwave {

// Filters a recording with the shared engine. A file has no live deadline, so
// every part is processed at full quality, however long it takes. The filtered
// and the original sound come back at the same place and with the same length.
// Used by the Windows and the Linux app.
class FileCleaner final {
 public:
  // `folder` holds separator.tflite and the two window files.
  explicit FileCleaner(const std::filesystem::path& folder);

  // Gains in decibels, -100 (mute) to +10. `boost` makes the filtered sound
  // louder by up to 20 dB and holds back loud parts, as live filtering does.
  void SetMix(int voice, int music, int background, int boost = 0);
  // Forgets the previous sound.
  void Reset();
  // Takes 48 kHz stereo and appends every finished frame to both outputs.
  void Push(std::span<const std::int16_t> stereo, std::vector<std::int16_t>& filtered, std::vector<std::int16_t>& original);
  // Appends what is left, so the total equals the total that was pushed.
  void Finish(std::vector<std::int16_t>& filtered, std::vector<std::int16_t>& original);

 private:
  void Step(std::vector<std::int16_t>& filtered, std::vector<std::int16_t>& original);
  [[nodiscard]] std::size_t Need() const { return (first_ ? StreamingDsp::kFirstInputFrames : StreamingDsp::kHopFrames) * 2; }

  StreamingDsp dsp_;
  AudioLevel level_;
  std::vector<std::int16_t> waiting_, sound_;
  std::vector<float> decoded_;
  StreamingDsp::HopStereo dry_{}, wet_{};
  AudioLevel::PcmHop hop_{};
  std::array<float, std::tuple_size_v<AudioLevel::PcmHop>> louder_{};
  int voice_, music_, background_, boost_ = 0;
  float gain_ = 1.0f;
  std::uint64_t received_ = 0, written_ = 0;
  bool first_ = true;
};

// Puts decoded blocks on the recording's own clock: a gap becomes silence and
// a repeated part is dropped, so the sound cannot drift from the picture.
class FileClock final {
 public:
  explicit FileClock(std::int64_t start_frame) : next_(start_frame) {}
  // `frame` is where the block begins. Returns false when nothing of it is left.
  bool Place(std::int64_t frame, std::vector<std::int16_t>& stereo);
  [[nodiscard]] std::int64_t Next() const { return next_; }

 private:
  std::int64_t next_;
  bool begun_ = false;
};

}  // namespace cleanwave
