// Checks file filtering without a window or a speaker: makes a small video with
// known sound, filters it, and compares place, length and picture times.
#include <windows.h>
#include <mfapi.h>
#include <mfidl.h>
#include <mfreadwrite.h>
#include <wrl/client.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <fstream>
#include <iostream>
#include <numbers>
#include <random>
#include <vector>

#include "file/FileCleaner.h"
#include "file/MediaFile.h"
#include "file/Mp4Times.h"

using Microsoft::WRL::ComPtr;
using cleanwave::FileError;
using cleanwave::MediaFile;
namespace fs = std::filesystem;

namespace {
int failures = 0;
void Expect(bool good, const std::string& what) { std::cout << (good ? "PASS " : "FAIL ") << what << std::endl; failures += good ? 0 : 1; }
void Must(HRESULT code, const char* what) { if (FAILED(code)) { char text[128]; std::snprintf(text, sizeof text, "%s 0x%08lX", what, static_cast<unsigned long>(code)); throw std::runtime_error(text); } }
constexpr std::int64_t kSecond = 10'000'000;

// Speech-like noise bursts of different length and pitch, so every place is recognisable.
std::vector<std::int16_t> Sound(int rate, double seconds) {
  std::mt19937 random(7);
  std::normal_distribution<double> noise;
  std::vector<std::int16_t> out(static_cast<std::size_t>(rate * seconds) * 2);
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

void MakeVideo(const fs::path& path, double seconds, bool with_sound) {
  constexpr UINT32 w = 320, h = 180, fps = 30, rate = 44100;
  ComPtr<IMFSinkWriter> writer;
  Must(MFCreateSinkWriterFromURL(path.c_str(), nullptr, nullptr, &writer), "writer");
  ComPtr<IMFMediaType> out, in;
  DWORD picture = 0, sound = 0;
  MFCreateMediaType(&out);
  out->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Video); out->SetGUID(MF_MT_SUBTYPE, MFVideoFormat_H264);
  out->SetUINT32(MF_MT_AVG_BITRATE, 400000); out->SetUINT32(MF_MT_INTERLACE_MODE, MFVideoInterlace_Progressive);
  MFSetAttributeSize(out.Get(), MF_MT_FRAME_SIZE, w, h); MFSetAttributeRatio(out.Get(), MF_MT_FRAME_RATE, fps, 1);
  Must(writer->AddStream(out.Get(), &picture), "video stream");
  MFCreateMediaType(&in);
  in->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Video); in->SetGUID(MF_MT_SUBTYPE, MFVideoFormat_NV12);
  in->SetUINT32(MF_MT_INTERLACE_MODE, MFVideoInterlace_Progressive);
  MFSetAttributeSize(in.Get(), MF_MT_FRAME_SIZE, w, h); MFSetAttributeRatio(in.Get(), MF_MT_FRAME_RATE, fps, 1);
  Must(writer->SetInputMediaType(picture, in.Get(), nullptr), "video input");
  if (with_sound) {
    ComPtr<IMFMediaType> aac, pcm;
    MFCreateMediaType(&aac);
    aac->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Audio); aac->SetGUID(MF_MT_SUBTYPE, MFAudioFormat_AAC);
    aac->SetUINT32(MF_MT_AUDIO_BITS_PER_SAMPLE, 16); aac->SetUINT32(MF_MT_AUDIO_NUM_CHANNELS, 2);
    aac->SetUINT32(MF_MT_AUDIO_SAMPLES_PER_SECOND, rate); aac->SetUINT32(MF_MT_AUDIO_AVG_BYTES_PER_SECOND, 20000);
    Must(writer->AddStream(aac.Get(), &sound), "sound stream");
    MFCreateMediaType(&pcm);
    pcm->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Audio); pcm->SetGUID(MF_MT_SUBTYPE, MFAudioFormat_PCM);
    pcm->SetUINT32(MF_MT_AUDIO_BITS_PER_SAMPLE, 16); pcm->SetUINT32(MF_MT_AUDIO_NUM_CHANNELS, 2); pcm->SetUINT32(MF_MT_AUDIO_SAMPLES_PER_SECOND, rate);
    Must(writer->SetInputMediaType(sound, pcm.Get(), nullptr), "sound input");
  }
  Must(writer->BeginWriting(), "begin");
  const auto write = [&](DWORD stream, const void* data, DWORD size, std::int64_t time, std::int64_t length) {
    ComPtr<IMFMediaBuffer> buffer; ComPtr<IMFSample> sample; BYTE* to = nullptr;
    MFCreateMemoryBuffer(size, &buffer); buffer->Lock(&to, nullptr, nullptr); std::memcpy(to, data, size); buffer->Unlock(); buffer->SetCurrentLength(size);
    MFCreateSample(&sample); sample->AddBuffer(buffer.Get()); sample->SetSampleTime(time); sample->SetSampleDuration(length);
    Must(writer->WriteSample(stream, sample.Get()), "sample");
  };
  const auto pcm = with_sound ? Sound(rate, seconds) : std::vector<std::int16_t>{};
  std::vector<BYTE> frame(w * h * 3 / 2, 128);
  const int frames = static_cast<int>(seconds * fps);
  for (int i = 0; i < frames; ++i) {
    for (UINT32 y = 0; y < h; ++y) for (UINT32 x = 0; x < w; ++x) frame[y * w + x] = static_cast<BYTE>(40 + ((x + y + static_cast<UINT32>(i) * 5) & 127));
    write(picture, frame.data(), static_cast<DWORD>(frame.size()), i * kSecond / fps, kSecond / fps);
    if (with_sound) {
      const std::size_t from = pcm.size() / 2 * static_cast<std::size_t>(i) / static_cast<std::size_t>(frames), to = pcm.size() / 2 * static_cast<std::size_t>(i + 1) / static_cast<std::size_t>(frames);
      write(sound, &pcm[from * 2], static_cast<DWORD>((to - from) * 4), static_cast<std::int64_t>(from) * kSecond / rate, static_cast<std::int64_t>(to - from) * kSecond / rate);
    }
  }
  Must(writer->Finalize(), "finalize");
}

void MakeWav(const fs::path& path, int rate, double seconds) {
  const auto pcm = Sound(rate, seconds);
  std::ofstream file(path, std::ios::binary);
  const auto put = [&](auto value) { file.write(reinterpret_cast<const char*>(&value), sizeof value); };
  const auto bytes = static_cast<std::uint32_t>(pcm.size() * 2);
  file << "RIFF"; put(bytes + 36u); file << "WAVEfmt "; put(16u); put(std::uint16_t{1}); put(std::uint16_t{2}); put(static_cast<std::uint32_t>(rate)); put(static_cast<std::uint32_t>(rate * 4)); put(std::uint16_t{4}); put(std::uint16_t{16});
  file << "data"; put(bytes);
  file.write(reinterpret_cast<const char*>(pcm.data()), bytes);
}

std::vector<std::int64_t> PictureTimes(const fs::path& path) {
  ComPtr<IMFSourceReader> reader;
  Must(MFCreateSourceReaderFromURL(path.c_str(), nullptr, &reader), "reader");
  std::vector<std::int64_t> times;
  while (true) {
    DWORD flags = 0; LONGLONG time = 0; ComPtr<IMFSample> sample;
    if (FAILED(reader->ReadSample(static_cast<DWORD>(MF_SOURCE_READER_FIRST_VIDEO_STREAM), 0, nullptr, &flags, &time, &sample))) break;
    if (sample) times.push_back(time);
    if (flags & MF_SOURCE_READERF_ENDOFSTREAM) break;
  }
  std::sort(times.begin(), times.end());
  return times;
}

struct Both { std::vector<std::int16_t> filtered, original; };
Both ReadAll(MediaFile& file, std::int64_t from, cleanwave::FileMix mix, std::size_t most = SIZE_MAX) {
  file.Seek(from, mix);
  Both out; std::vector<std::int16_t> a(9600 * 2), b(9600 * 2);
  while (out.filtered.size() / 2 < most) {
    const int n = file.Read(a.data(), b.data(), 9600);
    if (!n) break;
    out.filtered.insert(out.filtered.end(), a.begin(), a.begin() + n * 2);
    out.original.insert(out.original.end(), b.begin(), b.begin() + n * 2);
  }
  return out;
}

// Frames by which `b` is later than `a` around `place`, with the similarity found there.
std::pair<int, double> Offset(const std::vector<std::int16_t>& a, const std::vector<std::int16_t>& b, std::size_t place, int reach = 6000) {
  constexpr int window = 24000;
  int best = 0; double top = -2;
  const auto at = [](const std::vector<std::int16_t>& s, std::ptrdiff_t i) { return i < 0 || i * 2 >= static_cast<std::ptrdiff_t>(s.size()) ? 0.0 : static_cast<double>(s[static_cast<std::size_t>(i * 2)]); };
  const auto score = [&](int shift, int step) {
    double ab = 0, aa = 0, bb = 0;
    for (int i = 0; i < window; i += step) { const double x = at(a, static_cast<std::ptrdiff_t>(place) + i), y = at(b, static_cast<std::ptrdiff_t>(place) + i + shift); ab += x * y; aa += x * x; bb += y * y; }
    return aa > 0 && bb > 0 ? ab / std::sqrt(aa * bb) : 0.0;
  };
  for (int shift = -reach; shift <= reach; shift += 4) if (const double s = score(shift, 4); s > top) { top = s; best = shift; }
  const int middle = best; top = -2;
  for (int shift = middle - 8; shift <= middle + 8; ++shift) if (const double s = score(shift, 1); s > top) { top = s; best = shift; }
  return {best, top};
}

std::string Reason(const std::function<void()>& work) {
  try { work(); } catch (const FileError& e) { return e.what(); }
  return "none";
}
}  // namespace

// Prints what Windows reports for the first pictures after a place, to look into a file.
int Look(const fs::path& path, std::int64_t from) {
  CoInitializeEx(nullptr, COINIT_MULTITHREADED);
  Must(MFStartup(MF_VERSION, MFSTARTUP_LITE), "start");
  ComPtr<IMFSourceReader> reader;
  Must(MFCreateSourceReaderFromURL(path.c_str(), nullptr, &reader), "reader");
  reader->SetStreamSelection(static_cast<DWORD>(MF_SOURCE_READER_FIRST_AUDIO_STREAM), FALSE);
  if (from > 0) { PROPVARIANT at; PropVariantInit(&at); at.vt = VT_I8; at.hVal.QuadPart = from; Must(reader->SetCurrentPosition(GUID_NULL, at), "move"); }
  for (int i = 0; i < 8; ++i) {
    DWORD flags = 0; LONGLONG time = 0; ComPtr<IMFSample> sample; UINT32 key = 0; UINT64 decode = 0;
    if (FAILED(reader->ReadSample(static_cast<DWORD>(MF_SOURCE_READER_FIRST_VIDEO_STREAM), 0, nullptr, &flags, &time, &sample)) || !sample) break;
    sample->GetUINT32(MFSampleExtension_CleanPoint, &key);
    const bool has = SUCCEEDED(sample->GetUINT64(MFSampleExtension_DecodeTimestamp, &decode));
    std::cout << "  shown " << time / 10000.0 << " ms, decoded " << (has ? std::to_string(static_cast<std::int64_t>(decode) / 10000.0) : "?") << (key ? ", full picture" : "") << "\n";
  }
  return 0;
}

int wmain(int argc, wchar_t** argv) {
  if (argc == 4 && std::wstring_view(argv[1]) == L"--look") return Look(argv[2], std::wcstoll(argv[3], nullptr, 10) * 10000);
  if (argc < 3) { std::cerr << "usage: sukut_file_verify <engine folder> <empty work folder> [recordings to copy...]\n"; return 2; }
  const fs::path engine = argv[1], work = argv[2];
  try {
    CoInitializeEx(nullptr, COINIT_MULTITHREADED);
    Must(MFStartup(MF_VERSION, MFSTARTUP_LITE), "start");
    fs::create_directories(work);
    const auto video = work / L"درس #1 100%.mp4", copy = work / L"copy.mp4", part = work / L"part.mp4", sound = work / L"sound.m4a";
    MakeVideo(video, 12, true);
    MediaFile file(video, engine);
    Expect(file.HasVideo() && file.KeepsVideo(), "the picture can be kept");
    Expect(std::llabs(file.Duration() - 12 * kSecond) < kSecond / 5, "length " + std::to_string(file.Duration() / 10000) + " ms");

    constexpr cleanwave::FileMix same{0, 0, 0};
    const Both whole = ReadAll(file, 0, same);
    Expect(whole.filtered.size() == whole.original.size() && std::llabs(static_cast<long long>(whole.original.size() / 2) - 576000) < 4800, "preview length " + std::to_string(whole.original.size() / 2));
    const auto unity = Offset(whole.original, whole.filtered, 240000);
    Expect(unity.first == 0 && unity.second > .999, "filtered and original share one place (" + std::to_string(unity.first) + ", " + std::to_string(unity.second) + ")");
    for (const double second : {0.4, 3.37, 9.9}) {
      const Both jump = ReadAll(file, static_cast<std::int64_t>(second * kSecond), same, 60000);
      const std::vector<std::int16_t> rest(whole.original.begin() + static_cast<std::ptrdiff_t>(std::llround(second * 48000) * 2), whole.original.end());
      const auto found = Offset(rest, jump.original, 2000);
      Expect(std::abs(found.first) <= 1 && found.second > .99, "jump to " + std::to_string(second) + " s is " + std::to_string(found.first) + " frames away (" + std::to_string(found.second) + ")");
    }

    // Amplification: louder from the first moment on, held back at the top, and "Original" stays as it is.
    const auto loud = [](const std::vector<std::int16_t>& sound, std::size_t from, std::size_t to) {
      double sum = 0; for (std::size_t i = from * 2; i < std::min(to * 2, sound.size()); ++i) sum += static_cast<double>(sound[i]) * sound[i];
      return 10 * std::log10(sum / static_cast<double>((to - from) * 2) + 1e-9);
    };
    const auto peak = [](const std::vector<std::int16_t>& sound) { int top = 0; for (const auto x : sound) top = std::max(top, std::abs(static_cast<int>(x))); return top; };
    const Both louder = ReadAll(file, 0, {0, 0, 0, 6}, 96000), most = ReadAll(file, 0, {0, 0, 0, 20}, 96000);
    const double six = loud(louder.filtered, 0, 96000) - loud(whole.filtered, 0, 96000), early = loud(louder.filtered, 0, 4800) - loud(whole.filtered, 0, 4800);
    Expect(six > 2 && six < 6.1 && std::abs(early - six) < 2, "+6 dB amplification is " + std::to_string(six) + " dB louder, at the start " + std::to_string(early));
    Expect(peak(most.filtered) > 32000 && loud(most.filtered, 0, 96000) > loud(louder.filtered, 0, 96000), "+20 dB stays below the limit (peak " + std::to_string(peak(most.filtered)) + ")");
    Expect(std::equal(louder.original.begin(), louder.original.begin() + 96000, whole.original.begin()), "the original is not amplified");

    const auto began = GetTickCount64();
    int calls = 0;
    file.Save(copy, 0, file.Duration(), true, same, [&](double) { ++calls; return true; });
    std::cout << "saved 12 s in " << GetTickCount64() - began << " ms\n";
    Expect(calls > 5, "progress is reported");
    const auto before = PictureTimes(video), after = PictureTimes(copy);
    Expect(before == after && !after.empty(), "every picture frame keeps its time (" + std::to_string(before.size()) + "/" + std::to_string(after.size()) + ")");
    MediaFile saved(copy, engine);
    const Both heard = ReadAll(saved, 0, same);
    for (const std::size_t place : {24000u, 480000u}) {
      const auto found = Offset(whole.original, heard.original, place);
      Expect(std::abs(found.first) <= 96 && found.second > .97, "sound in the copy at " + std::to_string(place / 48000) + " s is " + std::to_string(found.first / 48.0) + " ms away (" + std::to_string(found.second) + ")");
    }

    const std::int64_t wanted = 35 * kSecond / 10, end = 82 * kSecond / 10, cut = file.VideoCut(wanted);
    Expect(cut <= wanted && cut >= 0, "cut at " + std::to_string(cut / 10000) + " ms for 3500 ms");
    file.Save(part, wanted, end, true, same, {});
    const auto pieces = PictureTimes(part);
    std::vector<std::int64_t> expected;
    for (const auto t : before) if (t >= cut && t < end) expected.push_back(t - cut);
    bool equal = pieces.size() == expected.size();
    for (std::size_t i = 0; equal && i < pieces.size(); ++i) equal = std::llabs(pieces[i] - expected[i]) < 2000;
    Expect(equal, "trimmed picture (" + std::to_string(pieces.size()) + "/" + std::to_string(expected.size()) + " frames)");
    MediaFile trimmed(part, engine);
    const Both less = ReadAll(trimmed, 0, same);
    const std::vector<std::int16_t> from_cut(whole.original.begin() + static_cast<std::ptrdiff_t>((cut * 48000 + kSecond / 2) / kSecond * 2), whole.original.end());
    const auto placed = Offset(from_cut, less.original, 60000);
    Expect(std::abs(placed.first) <= 96 && placed.second > .97, "trimmed sound is " + std::to_string(placed.first / 48.0) + " ms away (" + std::to_string(placed.second) + ")");

    file.Save(sound, wanted, end, false, cleanwave::FileMix{}, {});
    MediaFile audio(sound, engine);
    Expect(!audio.HasVideo() && std::llabs(audio.Duration() - (end - wanted)) < kSecond / 10, "audio-only copy, " + std::to_string(audio.Duration() / 10000) + " ms");

    for (const int rate : {8000, 22050, 44100, 48000, 96000}) {
      const auto wav = work / (L"tone-" + std::to_wstring(rate) + L".wav");
      MakeWav(wav, rate, 6);
      MediaFile plain(wav, engine);
      const Both read = ReadAll(plain, 0, same);
      Expect(!plain.HasVideo() && std::llabs(static_cast<long long>(read.original.size() / 2) - 288000) < 480, "WAV " + std::to_string(rate) + " Hz gives " + std::to_string(read.original.size() / 2) + " frames");
    }

    Expect(Reason([&] { file.Save(copy, 0, file.Duration(), true, same, [n = 0](double) mutable { return ++n < 4; }); }) == "cancelled", "cancelling stops");
    Expect(fs::exists(copy) && PictureTimes(copy) == after, "cancelling keeps an earlier file with that name");
    Expect(std::none_of(fs::directory_iterator(work), fs::directory_iterator{}, [](const auto& e) { return e.path().extension() == L".sukut-part"; }), "nothing unfinished is left");
    Expect(Reason([&] { file.Save(video, 0, file.Duration(), true, same, {}); }) == "same_file", "the original cannot be replaced");
    MakeVideo(work / L"silent.mp4", 2, false);
    Expect(Reason([&] { MediaFile(work / L"silent.mp4", engine); }) == "no_sound", "a video without sound is explained");
    std::ofstream(work / L"note.mp4") << "not a video";
    Expect(Reason([&] { MediaFile(work / L"note.mp4", engine); }) == "unsupported", "a damaged file is explained");
    Expect(Reason([&] { MediaFile(work / L"missing.mp4", engine); }) == "unavailable", "a missing file is explained");

    // Recordings from other programs: the copies stay in the work folder for a check with another player.
    for (int i = 3; i < argc; ++i) {
      const fs::path from = argv[i];
      MediaFile other(from, engine);
      const std::string label = "recording " + std::to_string(i - 2);
      const auto shown = cleanwave::FirstPicture(from);
      const auto full = work / (L"full-" + std::to_wstring(i - 2) + L".mp4"), piece = work / (L"piece-" + std::to_wstring(i - 2) + L".mp4");
      if (!other.KeepsVideo()) { std::cout << "SKIP " << label << " has no picture to keep\n"; continue; }
      other.Save(full, 0, other.Duration(), true, same, {});
      const auto a = PictureTimes(from), b = PictureTimes(full);
      Expect(!a.empty() && a.size() == b.size(), label + ": every picture is there (" + std::to_string(a.size()) + "/" + std::to_string(b.size()) + ")");
      std::int64_t worst = 0;
      for (std::size_t k = 0; k < std::min(a.size(), b.size()); ++k) worst = std::max<std::int64_t>(worst, std::llabs((a[k] - a[0]) - (b[k] - b[0])));
      Expect(worst < 12000, label + ": pictures at most " + std::to_string(worst / 10000.0) + " ms away");
      const auto first = cleanwave::FirstPicture(full);
      Expect(first && std::llabs(*first - shown.value_or(a[0])) < 12000, label + ": the first picture is shown at " + std::to_string(first.value_or(-1) / 10000.0) + " ms");
      const auto place = other.VideoCut(other.Duration() * 2 / 5);
      other.Save(piece, place, other.Duration() * 4 / 5, true, same, {});
      const auto start = cleanwave::FirstPicture(piece);
      Expect(start && std::llabs(*start) < 12000, label + ": cut at " + std::to_string(place / 10000.0) + " ms, first picture at " + std::to_string(start.value_or(-1) / 10000.0) + " ms");
      Expect(other.VideoCut(place) == place, label + ": the cut stays where it is");
    }
  } catch (const std::exception& e) { std::cout << "FAIL stopped: " << e.what() << "\n"; ++failures; }
  MFShutdown();
  std::cout << (failures ? "FAILED " : "PASSED ") << failures << " failures\n";
  return failures ? 1 : 0;
}
