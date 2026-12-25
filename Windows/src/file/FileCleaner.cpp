#include "file/FileCleaner.h"

#include <algorithm>
#include <cmath>

#include "audio/SukutGain.h"
#include "dsp/OfflineCleaner.h"

namespace cleanwave {

FileCleaner::FileCleaner(const std::filesystem::path& folder)
    : dsp_(folder / "separator.tflite", folder / "window_576_q15.bin", folder / "window_960_q15.bin"),
      decoded_(StreamingDsp::kFirstInputFrames * 2) {
  dsp_.SetHighBandGuard(true);
  level_.SetReductionPercent(100);
  SetMix(0, -100, 0);
  Reset();
}

void FileCleaner::SetMix(int voice, int music, int background, int boost) {
  boost_ = std::clamp(boost, 0, 20);
  voice_ = OfflineCleaner::DbToQ12(voice);
  music_ = OfflineCleaner::DbToQ12(music);
  background_ = OfflineCleaner::DbToQ12(background);
}

void FileCleaner::Reset() {
  dsp_.ResetAll();
  level_.ResetStreamState();
  waiting_.clear();
  sound_.clear();
  received_ = written_ = 0;
  first_ = true;
}

void FileCleaner::Step(std::vector<std::int16_t>& filtered, std::vector<std::int16_t>& original) {
  const std::size_t need = Need();
  const auto input = std::span(decoded_).first(need);
  DecodeStereoPcm16(std::span<const std::int16_t>(waiting_).first(need), input);
  dsp_.Process(input, first_, true, voice_, music_, background_, dry_, wet_);
  if (first_) level_.ResetAmount();
  level_.Render(dry_, wet_, hop_, false);
  if (boost_ > 0) {
    // A file is loud from its first sample on, not only after a moment.
    if (first_) gain_ = std::pow(10.0f, static_cast<float>(boost_) / 20.0f);
    ApplySukutGain(hop_, louder_, boost_, gain_);
    for (std::size_t i = 0; i < hop_.size(); ++i)
      hop_[i] = static_cast<std::int16_t>(std::clamp(std::lround(louder_[i] * 32768.0f), -32768L, 32767L));
  }
  waiting_.erase(waiting_.begin(), waiting_.begin() + static_cast<std::ptrdiff_t>(need));
  first_ = false;
  const auto frames = static_cast<std::ptrdiff_t>(std::min<std::uint64_t>(StreamingDsp::kHopFrames, received_ - written_));
  filtered.insert(filtered.end(), hop_.begin(), hop_.begin() + frames * 2);
  original.insert(original.end(), sound_.begin(), sound_.begin() + frames * 2);
  sound_.erase(sound_.begin(), sound_.begin() + frames * 2);
  written_ += static_cast<std::uint64_t>(frames);
}

void FileCleaner::Push(std::span<const std::int16_t> stereo, std::vector<std::int16_t>& filtered, std::vector<std::int16_t>& original) {
  received_ += stereo.size() / 2;
  waiting_.insert(waiting_.end(), stereo.begin(), stereo.end());
  sound_.insert(sound_.end(), stereo.begin(), stereo.end());
  while (waiting_.size() >= Need()) Step(filtered, original);
}

void FileCleaner::Finish(std::vector<std::int16_t>& filtered, std::vector<std::int16_t>& original) {
  while (written_ < received_) {
    if (waiting_.size() < Need()) waiting_.resize(Need(), 0);
    Step(filtered, original);
  }
}

bool FileClock::Place(std::int64_t frame, std::vector<std::int16_t>& stereo) {
  const auto count = static_cast<std::int64_t>(stereo.size() / 2);
  std::int64_t offset = frame - next_;
  // Time stamps are rounded. Only a real gap or repeat counts.
  if (begun_ && offset > -1920 && offset < 1920) offset = 0;
  begun_ = true;
  if (offset > 0) {
    offset = std::min<std::int64_t>(offset, 48000 * 30);
    stereo.insert(stereo.begin(), static_cast<std::size_t>(offset) * 2, 0);
  } else if (offset < 0) {
    if (-offset >= count) {
      stereo.clear();
      begun_ = false;
      return false;
    }
    stereo.erase(stereo.begin(), stereo.begin() + static_cast<std::ptrdiff_t>(-offset * 2));
  }
  next_ += static_cast<std::int64_t>(stereo.size() / 2);
  return !stereo.empty();
}

}  // namespace cleanwave
