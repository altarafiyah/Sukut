#include "file/Mp4Times.h"

#include <algorithm>
#include <cmath>
#include <fstream>
#include <limits>
#include <vector>

namespace cleanwave {
namespace {

constexpr std::uint32_t Tag(const char (&name)[5]) {
  return static_cast<std::uint32_t>(static_cast<unsigned char>(name[0])) << 24 | static_cast<std::uint32_t>(static_cast<unsigned char>(name[1])) << 16 |
         static_cast<std::uint32_t>(static_cast<unsigned char>(name[2])) << 8 | static_cast<unsigned char>(name[3]);
}
using Bytes = std::vector<unsigned char>;

struct Box { std::size_t at = 0, body = 0, end = 0; };  // places in the loaded "moov"

struct Movie {
  Bytes data;
  std::uint64_t at = 0;  // where "moov" begins in the file
  bool last = false;     // nothing follows it

  std::uint32_t U32(std::size_t i) const {
    return i + 4 > data.size() ? 0 : static_cast<std::uint32_t>(data[i]) << 24 | static_cast<std::uint32_t>(data[i + 1]) << 16 | static_cast<std::uint32_t>(data[i + 2]) << 8 | data[i + 3];
  }
  std::uint64_t U64(std::size_t i) const { return static_cast<std::uint64_t>(U32(i)) << 32 | U32(i + 4); }
  std::vector<Box> Find(const Box& in, std::uint32_t name) const {
    std::vector<Box> found;
    for (std::size_t i = in.body; i + 8 <= in.end;) {
      std::uint64_t size = U32(i);
      std::size_t head = 8;
      if (size == 1) { size = U64(i + 8); head = 16; }
      if (size == 0) size = in.end - i;
      if (size < head || size > in.end - i) break;
      if (U32(i + 4) == name) found.push_back({i, i + head, i + static_cast<std::size_t>(size)});
      i += static_cast<std::size_t>(size);
    }
    return found;
  }
  std::optional<Box> One(const Box& in, std::initializer_list<std::uint32_t> names) const {
    Box now = in;
    for (const auto name : names) {
      const auto found = Find(now, name);
      if (found.empty()) return std::nullopt;
      now = found.front();
    }
    return now;
  }
};

std::optional<Movie> Load(const std::filesystem::path& path) {
  std::ifstream file(path, std::ios::binary);
  file.seekg(0, std::ios::end);
  if (!file) return std::nullopt;
  const auto length = static_cast<std::uint64_t>(file.tellg());
  for (std::uint64_t at = 0; at + 8 <= length;) {
    unsigned char head[16]{};
    file.clear();
    file.seekg(static_cast<std::streamoff>(at));
    file.read(reinterpret_cast<char*>(head), sizeof head);
    Movie peek{Bytes(head, head + 16)};
    std::uint64_t size = peek.U32(0);
    if (size == 1) size = peek.U64(8);
    if (size == 0) size = length - at;
    if (size < 8 || size > length - at) return std::nullopt;
    if (peek.U32(4) == Tag("moov")) {
      if (size > 512ull * 1024 * 1024) return std::nullopt;
      Movie movie{Bytes(static_cast<std::size_t>(size)), at, at + size == length};
      file.clear();
      file.seekg(static_cast<std::streamoff>(at));
      if (!file.read(reinterpret_cast<char*>(movie.data.data()), static_cast<std::streamsize>(size))) return std::nullopt;
      return movie;
    }
    at += size;
  }
  return std::nullopt;
}

struct Track { Box box; double rate = 0, movie_rate = 0; std::int64_t first = 0; std::uint64_t length = 0; };

// The first picture or sound track, and the earliest time on its own clock.
std::optional<Track> Find(const Movie& movie, std::uint32_t wanted) {
  const Box all{0, 8, movie.data.size()};
  const auto header = movie.One(all, {Tag("mvhd")});
  if (!header) return std::nullopt;
  const bool long_header = movie.data[header->body] == 1;
  const double movie_rate = movie.U32(header->body + (long_header ? 20 : 12));
  for (const Box& track : movie.Find(all, Tag("trak"))) {
    const auto kind = movie.One(track, {Tag("mdia"), Tag("hdlr")});
    if (!kind || movie.U32(kind->body + 8) != wanted) continue;
    const auto clock = movie.One(track, {Tag("mdia"), Tag("mdhd")}), steps = movie.One(track, {Tag("mdia"), Tag("minf"), Tag("stbl"), Tag("stts")});
    if (!clock || !steps || movie_rate <= 0) return std::nullopt;
    const bool wide = movie.data[clock->body] == 1;
    Track out{track, static_cast<double>(movie.U32(clock->body + (wide ? 20 : 12))), movie_rate};
    out.length = wide ? movie.U64(clock->body + 24) : movie.U32(clock->body + 16);
    if (out.rate <= 0 || movie.U32(steps->body + 4) == 0) return std::nullopt;
    // Pictures are stored in decoding order, so the earliest one is among the first few.
    const auto shifts = movie.One(track, {Tag("mdia"), Tag("minf"), Tag("stbl"), Tag("ctts")});
    std::size_t step = steps->body + 8, shift = shifts ? shifts->body + 8 : 0;
    std::uint32_t left = movie.U32(step), same = shifts ? movie.U32(shift) : 0;
    std::int64_t decode = 0, first = std::numeric_limits<std::int64_t>::max();
    for (int i = 0; i < 64 && step + 8 <= steps->end; ++i) {
      std::int64_t moved = 0;
      if (shifts) {
        while (same == 0 && shift + 16 <= shifts->end) same = movie.U32(shift += 8);
        if (same) { moved = static_cast<std::int32_t>(movie.U32(shift + 4)); --same; }
      }
      first = std::min(first, decode + moved);
      decode += movie.U32(step + 4);
      if (left && --left == 0) left = movie.U32(step += 8);
    }
    out.first = first;
    return out;
  }
  return std::nullopt;
}

void Put(Bytes& out, std::uint32_t value) { for (int shift = 24; shift >= 0; shift -= 8) out.push_back(static_cast<unsigned char>(value >> shift)); }

// What the edit list says: how long nothing is played, and where the track's own clock then begins, in seconds.
struct Edit { double wait = 0, from = 0; };
Edit Read(const Movie& movie, const Track& track) {
  Edit edit;
  if (const auto list = movie.One(track.box, {Tag("edts"), Tag("elst")})) {
    const bool wide = movie.data[list->body] == 1;
    const std::size_t size = wide ? 20 : 12;
    for (std::size_t i = list->body + 8; i + size <= list->end; i += size) {
      const auto start = wide ? static_cast<std::int64_t>(movie.U64(i + 8)) : static_cast<std::int32_t>(movie.U32(i + 4));
      if (start >= 0) { edit.from = static_cast<double>(start) / track.rate; break; }
      edit.wait += static_cast<double>(wide ? movie.U64(i) : movie.U32(i)) / track.movie_rate;
    }
  }
  return edit;
}

}  // namespace

std::optional<std::int64_t> FirstPicture(const std::filesystem::path& path) {
  const auto movie = Load(path);
  const auto track = movie ? Find(*movie, Tag("vide")) : std::nullopt;
  if (!track) return std::nullopt;
  const Edit edit = Read(*movie, *track);
  return std::llround((edit.wait + std::max(0.0, static_cast<double>(track->first) / track->rate - edit.from)) * 1e7);
}

std::optional<std::int64_t> SoundClock(const std::filesystem::path& path) {
  const auto movie = Load(path);
  const auto track = movie ? Find(*movie, Tag("soun")) : std::nullopt;
  if (!track) return std::nullopt;
  const Edit edit = Read(*movie, *track);
  return std::llround((edit.wait - edit.from) * 1e7);
}

bool ShowFirstPictureAt(const std::filesystem::path& path, std::int64_t first, std::int64_t end) {
  auto movie = Load(path);
  if (!movie || !movie->last || movie->U32(0) == 1) return false;
  const auto track = Find(*movie, Tag("vide"));
  if (!track || !movie->Find(track->box, Tag("edts")).empty()) return false;
  const auto head = movie->Find(track->box, Tag("tkhd"));
  if (head.empty()) return false;
  if (track->first < 0 || first < 0 || end <= first) return false;
  const auto units = [&](std::int64_t time) { return static_cast<std::uint32_t>(std::llround(static_cast<double>(time) / 1e7 * track->movie_rate)); };
  Bytes list;
  const std::uint32_t wait = units(first), count = wait ? 2 : 1;
  Put(list, 24 + 12 * count); Put(list, Tag("edts"));
  Put(list, 16 + 12 * count); Put(list, Tag("elst")); Put(list, 0); Put(list, count);
  if (wait) { Put(list, wait); Put(list, 0xFFFFFFFFu); Put(list, 0x00010000u); }  // nothing is shown yet
  // Pictures after the end are only there because earlier ones need them.
  Put(list, units(end - first)); Put(list, static_cast<std::uint32_t>(track->first)); Put(list, 0x00010000u);
  // Everything after the movie's header would move, which is why it has to be the last part of the file.
  const auto grow = [&](std::size_t at) {
    const auto size = movie->U32(at) + static_cast<std::uint32_t>(list.size());
    for (int i = 0; i < 4; ++i) movie->data[at + static_cast<std::size_t>(i)] = static_cast<unsigned char>(size >> (24 - 8 * i));
  };
  if (movie->U32(track->box.at) == 1) return false;
  grow(0);
  grow(track->box.at);
  movie->data.insert(movie->data.begin() + static_cast<std::ptrdiff_t>(head.front().end), list.begin(), list.end());
  std::fstream file(path, std::ios::binary | std::ios::in | std::ios::out);
  file.seekp(static_cast<std::streamoff>(movie->at));
  file.write(reinterpret_cast<const char*>(movie->data.data()), static_cast<std::streamsize>(movie->data.size()));
  file.flush();
  return static_cast<bool>(file);
}

}  // namespace cleanwave
