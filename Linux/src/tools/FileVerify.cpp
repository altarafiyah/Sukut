// Checks "Filter a file" without a window or a speaker (Linux). FFmpeg makes the
// recordings and reads the copies again, so GStreamer never checks itself alone.
//   sukut_file_verify <engine folder> <empty work folder> [part]
// Parts: formats | edges | preview; all of them without one.
#include <cstring>
#include <algorithm>
#include <cmath>
#include <cstdio>
#include <fstream>
#include <functional>
#include <iostream>
#include <numbers>
#include <random>
#include <sstream>

#include <gst/gst.h>

#include "media/MediaFile.h"

using namespace sukut::media;
namespace fs = std::filesystem;

namespace {
int failures = 0;
void Expect(bool good, const std::string& what) { std::cout << (good ? "PASS " : "FAIL ") << what << std::endl; failures += good ? 0 : 1; }
constexpr std::int64_t kSecond = 1'000'000'000;
using Pcm = std::vector<std::int16_t>;

// Speech-like bursts of different length and pitch, so every place is recognisable.
Pcm Sound(int rate, double seconds) {
  std::mt19937 random(7);
  std::normal_distribution<double> noise;
  Pcm out(static_cast<std::size_t>(rate * seconds) * 2);
  double phase = 0, low = 0, level = 0;
  for (std::size_t i = 0; i < out.size() / 2; ++i) {
    const double t = static_cast<double>(i) / rate;
    const double wanted = std::fmod(t, .61) < .23 + .1 * std::sin(t * 3.1) ? 1 : 0;
    level += (wanted - level) * .002;
    phase += 2 * std::numbers::pi * (130 + 40 * std::sin(t * 2.3)) / rate;
    low += (noise(random) - low) * .3;
    const double value = level * (.25 * std::sin(phase) + .12 * std::sin(3 * phase) + .12 * low);
    out[2 * i] = static_cast<std::int16_t>(value * 20000);
    out[2 * i + 1] = static_cast<std::int16_t>(value * 14000);
  }
  return out;
}

std::string Run(std::vector<std::string> command, bool must = true) {
  std::vector<gchar*> args;
  for (auto& part : command) args.push_back(part.data());
  args.push_back(nullptr);
  gchar *out = nullptr, *errors = nullptr;
  gint status = 1;
  g_spawn_sync(nullptr, args.data(), nullptr, G_SPAWN_SEARCH_PATH, nullptr, nullptr, &out, &errors, &status, nullptr);
  const std::string text = out ? out : "", trouble = errors ? errors : "";
  g_free(out);
  g_free(errors);
  if (must && status != 0) throw std::runtime_error(command[0] + ": " + trouble.substr(0, 400));
  return text;
}
Pcm Load(const fs::path& path) {
  std::ifstream in(path, std::ios::binary);
  std::string bytes((std::istreambuf_iterator<char>(in)), {});
  Pcm out(bytes.size() / 4 * 2);
  std::memcpy(out.data(), bytes.data(), out.size() * 2);
  return out;
}
// What another player hears, from time 0 on.
Pcm Heard(const fs::path& path) {
  const fs::path raw = path.string() + ".raw";
  Run({"ffmpeg", "-v", "error", "-y", "-i", path, "-vn", "-af", "aresample=48000:async=1:first_pts=0", "-ac", "2", "-f", "s16le", raw});
  return Load(raw);
}
std::vector<double> Pictures(const fs::path& path) {
  std::istringstream text(Run({"ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "frame=best_effort_timestamp_time", "-of", "csv=p=0", path}));
  std::vector<double> times;
  for (std::string line; std::getline(text, line);) if (!line.empty() && line[0] != 'N') times.push_back(std::atof(line.c_str()));
  return times;
}

// Frames by which `b` is later than `a` at `place`, with the similarity found there.
std::pair<int, double> Offset(const Pcm& a, const Pcm& b, std::size_t place, int reach = 6000) {
  constexpr int window = 24000;
  int best = 0;
  double top = -2;
  const auto at = [](const Pcm& s, std::ptrdiff_t i) { return i < 0 || i * 2 >= static_cast<std::ptrdiff_t>(s.size()) ? 0.0 : static_cast<double>(s[static_cast<std::size_t>(i * 2)]); };
  const auto score = [&](int shift, int step) {
    double ab = 0, aa = 0, bb = 0;
    for (int i = 0; i < window; i += step) { const double x = at(a, static_cast<std::ptrdiff_t>(place) + i), y = at(b, static_cast<std::ptrdiff_t>(place) + i + shift); ab += x * y; aa += x * x; bb += y * y; }
    return aa > 0 && bb > 0 ? ab / std::sqrt(aa * bb) : 0.0;
  };
  for (int shift = -reach; shift <= reach; shift += 4) if (const double s = score(shift, 4); s > top) { top = s; best = shift; }
  const int middle = best;
  top = -2;
  for (int shift = middle - 8; shift <= middle + 8; ++shift) if (const double s = score(shift, 1); s > top) { top = s; best = shift; }
  return {best, top};
}
std::string Ms(int frames) { char text[32]; std::snprintf(text, sizeof text, "%.2f ms", frames / 48.0); return text; }
Pcm From(const Pcm& sound, std::int64_t time) { return {sound.begin() + static_cast<std::ptrdiff_t>((time * 48 + 500'000) / 1'000'000 * 2), sound.end()}; }
std::string Reason(const std::function<void()>& work) { try { work(); } catch (const FileError& e) { return e.what(); } return "none"; }

struct Kind { std::string name; int rate; std::vector<std::string> coding; };
const FileMix kSame{0, 0, 0};

void Formats(const fs::path& engine, const fs::path& work) {
  const std::vector<Kind> kinds = {
      {"درس #1 100%.mp4", 44100, {"-c:v", "libx264", "-bf", "3", "-g", "30", "-c:a", "aac", "-b:a", "160k"}},
      {"b48.mkv", 48000, {"-c:v", "libx264", "-bf", "2", "-g", "30", "-c:a", "libmp3lame", "-b:a", "192k"}},
      {"c.mov", 48000, {"-c:v", "libx264", "-bf", "0", "-g", "30", "-c:a", "pcm_s16le"}},
      {"d.webm", 48000, {"-c:v", "libvpx-vp9", "-deadline", "realtime", "-cpu-used", "8", "-g", "30", "-c:a", "libopus"}},
      {"e.ts", 48000, {"-c:v", "libx264", "-bf", "2", "-g", "30", "-c:a", "aac"}},
      {"hevc.mp4", 48000, {"-c:v", "libx265", "-preset", "ultrafast", "-x265-params", "log-level=none:open-gop=0", "-tag:v", "hvc1", "-g", "30", "-c:a", "aac"}},
      {"av1.mp4", 48000, {"-c:v", "libsvtav1", "-preset", "10", "-g", "30", "-c:a", "aac"}},
      {"f.mp3", 44100, {"-vn", "-c:a", "libmp3lame", "-b:a", "192k"}},
      {"g.flac", 96000, {"-vn", "-c:a", "flac"}},
      {"h.ogg", 44100, {"-vn", "-c:a", "libvorbis"}},
      {"i.m4a", 22050, {"-vn", "-c:a", "aac"}},
      {"j.wav", 8000, {"-vn", "-c:a", "pcm_s16le"}},
  };
  const char* only = std::getenv("SUKUT_KIND");  // for example hevc
  for (const auto& kind : kinds) {
    if (only && kind.name.find(only) == std::string::npos) continue;
    try {
      const fs::path source = work / kind.name, raw = work / ("sound-" + std::to_string(kind.rate));
      if (!fs::exists(raw)) { const Pcm pcm = Sound(kind.rate, 9); std::ofstream(raw, std::ios::binary).write(reinterpret_cast<const char*>(pcm.data()), static_cast<std::streamsize>(pcm.size() * 2)); }
      std::vector<std::string> make = {"ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc=s=320x180:r=30:d=9", "-f", "s16le", "-ar", std::to_string(kind.rate), "-ac", "2", "-i", raw, "-pix_fmt", "yuv420p", "-threads", "2"};
      make.insert(make.end(), kind.coding.begin(), kind.coding.end());
      make.push_back(source);
      Run(make);
      MediaFile file(source, engine);
      const bool video = kind.coding[0] == "-c:v";
      Expect(file.HasVideo() == video && file.KeepsVideo() == video && std::llabs(file.Duration() - 9 * kSecond) < kSecond / 4, kind.name + ": opened, " + std::to_string(file.Duration() / 1'000'000) + " ms, copy is " + file.Ending(video));
      // An MPEG-TS clock begins anywhere. Ours begins with the first real sound, one AAC
      // block (the encoder's own) after FFmpeg's. Sound and picture are both measured from there.
      const bool stream = kind.name == "e.ts";
      constexpr double block = 1024 / 48000.0;
      const Pcm truth = stream ? From(Heard(source), std::llround(block * 1e9)) : Heard(source);
      Pcm filtered, original;
      file.Read(0, file.Duration(), kSame, filtered, original);
      // GStreamer leaves an MP3 encoder's own 1105 frames (23-25 ms) in; FFmpeg removes them.
      const bool mp3 = std::find(kind.coding.begin(), kind.coding.end(), "libmp3lame") != kind.coding.end();
      const int near = mp3 ? 1250 : 48, limit = mp3 ? 1250 : 240;
      const auto read = Offset(truth, original, 200000);
      const auto both = Offset(original, filtered, 200000);
      Expect(std::abs(read.first) <= near && read.second > .98 && both.first == 0 && both.second > .99, kind.name + ": read " + Ms(read.first) + " away, filtered " + std::to_string(both.first) + " frames from original");

      const fs::path copy = work / ("copy-" + kind.name + file.Ending(video)), part = work / ("part-" + kind.name + file.Ending(video));
      file.Save(copy, 0, file.Duration(), video, kSame, {});
      const Pcm heard = Heard(copy);
      const auto early = Offset(truth, heard, 20000), late = Offset(truth, heard, 390000);
      Expect(std::abs(early.first) <= limit && std::abs(late.first) <= limit && early.second > .95 && late.second > .95, kind.name + ": copy is " + Ms(early.first) + " away at the start, " + Ms(late.first) + " at the end");
      const std::int64_t wanted = 3'500'000'000, end = 7'200'000'000, cut = video ? file.VideoCut(wanted) : wanted;
      file.Save(part, wanted, end, video, kSame, {});
      const auto less = Offset(From(truth, cut), Heard(part), 40000);
      Expect(cut <= wanted && cut > wanted - 1'100'000'000 && std::abs(less.first) <= limit && less.second > .95, kind.name + ": trimmed from " + std::to_string(cut / 1'000'000) + " ms, sound " + Ms(less.first) + " away");
      if (!video) continue;
      const auto before = Pictures(source), after = Pictures(copy), piece = Pictures(part);
      double worst = 0;
      // The sound begins at 0 in both, so equal picture times mean equal sync.
      const double base = stream ? std::atof(Run({"ffprobe", "-v", "error", "-show_entries", "format=start_time", "-of", "csv=p=0", source}).c_str()) + block : 0;
      for (std::size_t i = 0; i < std::min(before.size(), after.size()); ++i) worst = std::max(worst, std::fabs(before[i] - base - after[i]));
      Expect(before.size() == after.size() && !after.empty() && worst < .005, kind.name + ": " + std::to_string(after.size()) + "/" + std::to_string(before.size()) + " pictures, at most " + std::to_string(worst * 1000) + " ms away");
      std::vector<double> expected;
      for (const double t : before) if (t - base > static_cast<double>(cut) / 1e9 - .002) expected.push_back(t - base - static_cast<double>(cut) / 1e9);
      worst = 0;
      for (std::size_t i = 0; i < piece.size(); ++i) worst = std::max(worst, i < expected.size() ? std::fabs(piece[i] - expected[i]) : 9);
      const double full = static_cast<double>(end - cut) / 1e9 * 30;
      Expect(std::fabs(static_cast<double>(piece.size()) - full) <= 3.5 && worst < .005, kind.name + ": trimmed to " + std::to_string(piece.size()) + " pictures (" + std::to_string(full) + "), at most " + std::to_string(worst * 1000) + " ms away");
    } catch (const std::exception& e) { Expect(false, kind.name + ": " + e.what()); }
  }
}

fs::path Plain(const fs::path& work, const std::string& name, int seconds) {
  const fs::path raw = work / (name + ".raw"), video = work / name;
  const Pcm pcm = Sound(48000, seconds);
  std::ofstream(raw, std::ios::binary).write(reinterpret_cast<const char*>(pcm.data()), static_cast<std::streamsize>(pcm.size() * 2));
  Run({"ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc=s=320x180:r=30:d=" + std::to_string(seconds), "-f", "s16le", "-ar", "48000", "-ac", "2", "-i", raw, "-pix_fmt", "yuv420p", "-threads", "2", "-c:v", "libx264", "-g", "30", "-c:a", "aac", "-b:a", "160k", video});
  return video;
}

void Edges(const fs::path& engine, const fs::path& work) {
  const fs::path video = Plain(work, "edge.mp4", 8), copy = work / "edge copy.mp4";
  MediaFile file(video, engine);
  std::ofstream(copy) << "earlier";
  int calls = 0;
  Expect(Reason([&] { file.Save(copy, 0, file.Duration(), true, kSame, [&](double) { return ++calls < 6; }); }) == "cancelled", "cancelling stops");
  Expect(fs::file_size(copy) == 7, "cancelling keeps an earlier file with that name");
  double last = 0;
  bool forward = true;
  file.Save(copy, 0, file.Duration(), true, FileMix{}, [&](double part) { forward = forward && part >= last; last = part; return true; });
  Expect(forward && last == 1 && fs::file_size(copy) > 1000, "progress runs to the end and the earlier file is replaced");
  Expect(std::none_of(fs::directory_iterator(work), fs::directory_iterator{}, [](const auto& e) { return e.path().extension() == ".sukut-part"; }), "nothing unfinished is left");
  Expect(Reason([&] { file.Save(video, 0, file.Duration(), true, kSame, {}); }) == "same_file", "the original cannot be replaced");
  fs::create_symlink(video, work / "link.mp4");
  Expect(Reason([&] { file.Save(work / "link.mp4", 0, file.Duration(), true, kSame, {}); }) == "same_file", "nor through a link");
  Expect(Reason([&] { file.Save(work / "none" / "x.mp4", 0, file.Duration(), true, kSame, {}); }) == "save_failed", "a missing folder is explained");
  Expect(Reason([&] { file.Save("/dev/full/x.mp4", 0, file.Duration(), true, kSame, {}); }) == "save_failed", "a place that can't be written is explained");
  if (fs::exists("/tiny")) Expect(Reason([&] { file.Save("/tiny/x.mp4", 0, file.Duration(), true, kSame, {}); }) == "no_space" && fs::is_empty("/tiny"), "a full disk is explained");
  Run({"ffmpeg", "-v", "error", "-y", "-i", video, "-an", "-c", "copy", work / "silent.mp4"});
  Expect(Reason([&] { MediaFile(work / "silent.mp4", engine); }) == "no_sound", "a video without sound is explained");
  std::ofstream(work / "note.mp4") << "not a video";
  Expect(Reason([&] { MediaFile(work / "note.mp4", engine); }) == "unsupported", "a damaged file is explained");
  Expect(Reason([&] { MediaFile(work / "missing.mp4", engine); }) == "unavailable", "a missing file is explained");
  Run({"ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "sine=f=300:d=4", "-f", "lavfi", "-i", "color=red:s=64x64:d=1", "-map", "0", "-map", "1", "-frames:v", "1", "-c:v", "mjpeg", "-c:a", "aac", "-disposition:v:0", "attached_pic", work / "cover.m4a"});
  Expect(!MediaFile(work / "cover.m4a", engine).HasVideo(), "a cover picture is not a video");
  // Sound that begins two seconds into the video.
  Run({"ffmpeg", "-v", "error", "-y", "-i", video, "-itsoffset", "2", "-i", video, "-map", "0:v", "-map", "1:a", "-c", "copy", "-t", "8", work / "late.mkv"});
  MediaFile late(work / "late.mkv", engine);
  late.Save(work / "late copy.mp4", 0, late.Duration(), true, kSame, {});
  const auto found = Offset(Heard(work / "late.mkv"), Heard(work / "late copy.mp4"), 200000);
  Expect(std::abs(found.first) <= 240 && found.second > .95, "late sound stays late (" + Ms(found.first) + " away)");
  Expect(SuggestedName("Lecture.mkv") == "Lecture – Sukut" && SuggestedName("درس 1.2.mp3") == "درس 1.2 – Sukut" && SuggestedName("Lecture – Sukut.mp4") == "Lecture – Sukut", "names");
  Expect(TimeText(5'900'000'000) == "0:05" && TimeText(3'723'000'000'000) == "1:02:03" && TimeText(-1) == "0:00", "times");
}

void Playing(const fs::path& engine, const fs::path& work) {
  const auto file = std::make_shared<MediaFile>(Plain(work, "play.mp4", 10), engine);
  const Pcm truth = Heard(file->Path());
  const fs::path played = work / "played.raw";
  GMainLoop* loop = g_main_loop_new(nullptr, FALSE);
  int pictures = 0, changes = 0;
  std::string failed;
  const auto wait = [&](int ms) { g_timeout_add(static_cast<guint>(ms), +[](gpointer l) -> gboolean { g_main_loop_quit(static_cast<GMainLoop*>(l)); return G_SOURCE_REMOVE; }, loop); g_main_loop_run(loop); };
  const auto until = [&](const std::function<bool()>& done, int ms) { for (int i = 0; i < ms / 20 && !done() && failed.empty(); ++i) wait(20); return done(); };
  Preview preview(file, kSame, "", {[&](std::shared_ptr<Preview::Picture> p) { pictures += p->width == 320 && p->height == 180 ? 1 : 0; }, [&] { ++changes; }, [&](const std::string& why) { failed = why; }},
                  "capsfilter caps=audio/x-raw,format=S16LE,rate=48000,channels=2 ! filesink sync=true buffer-mode=unbuffered location=" + played.string());
  Expect(until([&] { return changes > 0 && pictures > 0; }, 20000), "the first picture shows while paused " + failed);
  Expect(!preview.Playing() && preview.Position() == 0, "it waits at the start");
  const auto began = g_get_monotonic_time();
  preview.Play();
  wait(3000);
  const double clock = static_cast<double>(g_get_monotonic_time() - began) / 1e6, at = static_cast<double>(preview.Position()) / 1e9;
  Expect(std::fabs(clock - at) < .3, "plays in real time (" + std::to_string(at) + " s after " + std::to_string(clock) + " s)");
  Expect(pictures > 50, std::to_string(pictures) + " pictures in three seconds");
  preview.SetOriginal(true);
  wait(800);
  preview.Pause();
  const auto held = preview.Position();
  wait(300);
  Expect(preview.Position() == held && held > 3 * kSecond, "pausing keeps the place");
  fs::copy_file(played, work / "played-first.raw", fs::copy_options::overwrite_existing);
  const auto first = Offset(truth, Load(played), 24000);
  Expect(std::abs(first.first) <= 2 && first.second > .99, "filtered sound is " + std::to_string(first.first) + " frames from its place");
  const auto second = Offset(truth, Load(played), 135000);
  Expect(std::abs(second.first) <= 2 && second.second > .99, "Original continues " + std::to_string(second.first) + " frames from the same place");
  const auto size = fs::file_size(played);
  for (int i = 0; i < 12; ++i) preview.Seek((1 + i % 5) * kSecond);  // a quick drag
  preview.Seek(6'250'000'000);
  Expect(until([&] { return changes > 0 && preview.Position() == 6'250'000'000; }, 5000), "a drag ends at its last place");
  wait(1500);
  preview.SetOriginal(false);
  preview.Play();
  wait(1600);
  Expect(std::fabs(static_cast<double>(preview.Position()) / 1e9 - 7.85) < .5, "it continues there (" + std::to_string(preview.Position() / 1'000'000) + " ms)");
  const auto now = preview.Position();
  preview.SetMix({0, -100, -100});
  Expect(std::llabs(preview.Position() - now) < kSecond / 5, "another mode keeps the place");
  Expect(until([&] { return !preview.Playing(); }, 9000), "it stops at the end");
  Expect(std::llabs(preview.Position() - file->Duration()) < kSecond / 20 && failed.empty(), "the end is shown " + failed);
  Pcm tail = Load(played);
  tail.erase(tail.begin(), tail.begin() + static_cast<std::ptrdiff_t>(size / 2));
  // The file keeps what was prepared at each place of the drag; the last stretch is what played.
  g_main_loop_unref(loop);
}
}  // namespace

int main(int argc, char** argv) {
  if (argc < 3) { std::cerr << "usage: sukut_file_verify <engine folder> <empty work folder> [formats|edges|preview]\n"; return 2; }
  const fs::path engine = argv[1], work = argv[2];
  const std::string part = argc > 3 ? argv[3] : "";
  try {
    fs::create_directories(work);
    if (part.empty() || part == "formats") Formats(engine, work);
    if (part.empty() || part == "edges") Edges(engine, work);
    if (part.empty() || part == "preview") Playing(engine, work);
  } catch (const std::exception& e) { Expect(false, std::string("stopped: ") + e.what()); }
  std::cout << (failures ? "FAILED " : "PASSED ") << failures << " failures" << std::endl;
  return failures ? 1 : 0;
}
