#pragma once

// MP4 and MOV files can say that a track starts at another point of its own clock
// (an "edit list"). Videos with B-frames and AAC sound nearly always do. Media
// Foundation neither follows nor writes that note, so it is read from the original
// and written into the copy here.
#include <cstdint>
#include <filesystem>
#include <optional>

namespace cleanwave {

// When the first picture is really shown, in 100 ns, or nothing when the file is
// another type or doesn't say it in the usual place.
std::optional<std::int64_t> FirstPicture(const std::filesystem::path& path);

// When the sound track's own clock begins, in 100 ns. It is a little before zero when the
// first sound belongs to the encoder and is not meant to be heard.
std::optional<std::int64_t> SoundClock(const std::filesystem::path& path);

// Makes a finished MP4 show its first picture at `first` and its last one until `end`
// (100 ns). The file may not be in use. Returns false when the file has an unexpected shape; it is then unchanged.
bool ShowFirstPictureAt(const std::filesystem::path& path, std::int64_t first, std::int64_t end);

}  // namespace cleanwave
