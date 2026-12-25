#pragma once

// "Filter a file": reads a video or an audio recording with GStreamer, runs it
// through Sukut's engine, previews it and saves a separate copy. Nothing here
// needs sukut-host or Sukut's output, so live filtering is never touched.
#include <cstdint>
#include <filesystem>
#include <functional>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

namespace sukut::media {

// Why a file can't be used: unavailable, no_sound, unsupported, protected,
// no_space, save_failed, same_file or cancelled. The page explains each one.
class FileError : public std::runtime_error {
 public:
  using std::runtime_error::runtime_error;
};

// The first use after an update looks through GStreamer's plugins, which can take
// seconds on a slow disk. This does it in the background, so opening a file doesn't wait.
void WarmUp();

// Decibels, -100 (mute) to +10. `boost` makes the filtered sound louder, 0 to +20.
struct FileMix {
  int voice = 0, music = -100, background = 0, boost = 0;
  bool operator==(const FileMix&) const = default;
};

// The name of the preview's stream. sukut-host leaves it alone (PipeWireBridge),
// because filtering it again would change "Original" too.
inline constexpr const char* kPreviewStream = "sukut-file-preview";

// Times are nanoseconds from the beginning of the recording.
class MediaFile {
 public:
  // Slow; call it away from the window's thread. `engine` holds the sealed files.
  MediaFile(std::filesystem::path path, std::filesystem::path engine);
  ~MediaFile();
  MediaFile(const MediaFile&) = delete;
  MediaFile& operator=(const MediaFile&) = delete;

  const std::filesystem::path& Path() const { return path_; }
  const std::filesystem::path& Engine() const { return engine_; }
  std::int64_t Duration() const { return duration_; }
  std::int64_t Origin() const { return origin_; }  // what the file's own clock shows at our 0
  bool HasVideo() const { return !video_.empty(); }
  bool KeepsVideo() const { return keeps_video_; }  // the picture is copied, never encoded again
  std::string Ending(bool video) const;             // ".mp4", ".mkv", ".m4a" or ".opus"

  // The latest place at or before `time` where the picture can be cut.
  std::int64_t VideoCut(std::int64_t time) const;

  // Writes a separate copy. `progress` gets 0..1 and returns false to cancel.
  // The file appears under its name only when it is complete.
  void Save(const std::filesystem::path& target, std::int64_t start, std::int64_t end, bool video, FileMix mix,
            const std::function<bool(double)>& progress) const;

  // Filters a part without playing it (the checks use this).
  void Read(std::int64_t start, std::int64_t end, FileMix mix, std::vector<std::int16_t>& filtered, std::vector<std::int16_t>& original) const;

 private:
  std::filesystem::path path_, engine_;
  std::int64_t duration_ = 0, origin_ = 0;
  std::string video_;  // the picture's format, empty for sound only
  bool keeps_video_ = false;
};

// Plays a recording before and after filtering. Both sounds are made together
// and one is chosen just before the speaker, so switching keeps the position.
// Use it from the main loop's thread.
class Preview {
 public:
  struct Picture { std::vector<std::uint8_t> rgba; int width = 0, height = 0; };
  struct Events {
    std::function<void(std::shared_ptr<Picture>)> picture;
    std::function<void()> changed;                    // ready, or the end was reached
    std::function<void(const std::string&)> failed;   // a FileError reason
  };
  // `output`: the speaker behind live filtering, or empty for the default.
  // `sink`: a GStreamer description instead of PipeWire's sink (the checks use this).
  Preview(std::shared_ptr<MediaFile> file, FileMix mix, const std::string& output, Events events, const std::string& sink = {});
  ~Preview();
  Preview(const Preview&) = delete;
  Preview& operator=(const Preview&) = delete;

  void Play();
  void Pause();
  bool Playing() const;
  void Seek(std::int64_t time);
  std::int64_t Position() const;
  void SetOriginal(bool original);
  bool Original() const;
  void SetMix(FileMix mix);

 private:
  struct Work;
  std::shared_ptr<Work> work_;
};

// "Lecture.mp4" becomes "Lecture – Sukut".
std::string SuggestedName(const std::string& original);
// A name in the folder that nothing uses yet: "Lecture – Sukut.mp4", then "Lecture – Sukut (2).mp4".
std::filesystem::path FreeName(const std::filesystem::path& folder, const std::string& original, const std::string& ending);
std::string TimeText(std::int64_t time);

}  // namespace sukut::media
