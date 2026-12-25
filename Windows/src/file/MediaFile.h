#pragma once

#include <cstdint>
#include <filesystem>
#include <functional>
#include <memory>
#include <stdexcept>
#include <vector>

namespace cleanwave {

// Why a recording cannot be used or saved. The window has a message for each.
class FileError : public std::runtime_error {
 public:
  using std::runtime_error::runtime_error;  // "unavailable", "no_sound", "unsupported", "protected", "no_space", "save_failed", "same_file", "cancelled"
};

struct FileMix { int voice = 0, music = -100, background = 0, boost = 0; };

// One recording the person chose. It is only read. Times are in 100 ns units.
class MediaFile final {
 public:
  MediaFile(std::filesystem::path path, std::filesystem::path engine);
  ~MediaFile();
  MediaFile(const MediaFile&) = delete;
  MediaFile& operator=(const MediaFile&) = delete;

  [[nodiscard]] std::int64_t Duration() const { return duration_; }
  [[nodiscard]] bool HasVideo() const { return has_video_; }
  // The picture can be copied into an MP4 file without encoding it again.
  [[nodiscard]] bool KeepsVideo() const { return keeps_video_; }
  // The last place at or before `time` where the picture can be cut.
  [[nodiscard]] std::int64_t VideoCut(std::int64_t time) const;

  // Preview: 48 kHz stereo from any place. Returns the number of frames, 0 at the end.
  void Seek(std::int64_t time, FileMix mix);
  int Read(std::int16_t* filtered, std::int16_t* original, int frames);

  // Writes a filtered copy. `progress` returns false to stop.
  void Save(const std::filesystem::path& target, std::int64_t start, std::int64_t end, bool video, FileMix mix,
            const std::function<bool(double)>& progress) const;

 private:
  class Reader;
  struct Preview;
  std::filesystem::path path_, engine_;
  std::int64_t duration_ = 0;
  // Media Foundation reports pictures and sound this much later than other programs show and play them.
  // Copies use the true times. The preview keeps Media Foundation's, like the player beside it.
  std::int64_t late_ = 0, sound_late_ = 0;
  bool has_video_ = false, keeps_video_ = false;
  std::unique_ptr<Preview> preview_;
};

}  // namespace cleanwave
