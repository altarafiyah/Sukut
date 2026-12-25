#include "file/MediaFile.h"

#include <windows.h>
#include <codecapi.h>
#include <mfapi.h>
#include <mferror.h>
#include <mfidl.h>
#include <mfreadwrite.h>
#include <wrl/client.h>

#include <algorithm>
#include <cstring>
#include <deque>
#include <functional>
#include <queue>
#include <system_error>

#include "file/FileCleaner.h"
#include "file/Mp4Times.h"

using Microsoft::WRL::ComPtr;

namespace cleanwave {
namespace {

constexpr std::int64_t kSecond = 10'000'000;
constexpr std::int64_t kRate = 48000;
constexpr UINT32 kBytesPerSecond = 24000;  // AAC at 192 kbit/s
constexpr DWORD kAudio = static_cast<DWORD>(MF_SOURCE_READER_FIRST_AUDIO_STREAM), kVideo = static_cast<DWORD>(MF_SOURCE_READER_FIRST_VIDEO_STREAM);

std::int64_t Frames(std::int64_t time) { return (time * kRate + kSecond / 2) / kSecond; }
std::int64_t Time(std::int64_t frames) { return (frames * kSecond + kRate / 2) / kRate; }

[[noreturn]] void Fail(HRESULT code, const char* reason) {
  switch (code) {
    case HRESULT_FROM_WIN32(ERROR_DISK_FULL):
    case HRESULT_FROM_WIN32(ERROR_HANDLE_DISK_FULL): throw FileError("no_space");
    case MF_E_DRM_UNSUPPORTED:
    case MF_E_LICENSE_INCORRECT_RIGHTS: throw FileError("protected");
    default: throw FileError(reason);
  }
}
void Check(HRESULT code, const char* reason) { if (FAILED(code)) Fail(code, reason); }

struct Platform {
  Platform() { Check(MFStartup(MF_VERSION, MFSTARTUP_LITE), "unsupported"); }
  ~Platform() { MFShutdown(); }
};

ComPtr<IMFSourceReader> Open(const std::filesystem::path& path) {
  // A byte stream takes any file name; an address would misread # and %.
  ComPtr<IMFByteStream> bytes;
  Check(MFCreateFile(MF_ACCESSMODE_READ, MF_OPENMODE_FAIL_IF_NOT_EXIST, MF_FILEFLAGS_NONE, path.c_str(), &bytes), "unavailable");
  ComPtr<IMFSourceReader> reader;
  Check(MFCreateSourceReaderFromByteStream(bytes.Get(), nullptr, &reader), "unsupported");
  Check(reader->SetStreamSelection(static_cast<DWORD>(MF_SOURCE_READER_ALL_STREAMS), FALSE), "unsupported");
  return reader;
}

void Move(IMFSourceReader* reader, std::int64_t time) {
  PROPVARIANT place;
  PropVariantInit(&place);
  place.vt = VT_I8;
  place.hVal.QuadPart = time;
  Check(reader->SetCurrentPosition(GUID_NULL, place), "unsupported");
}

bool SameFile(const std::filesystem::path& a, const std::filesystem::path& b) {
  std::error_code problem;
  return std::filesystem::exists(b, problem) && std::filesystem::equivalent(a, b, problem);
}

}  // namespace

// Decodes the first sound track to 48 kHz stereo on the recording's clock.
class MediaFile::Reader final {
 public:
  // `late` is how much later than the truth the reported times are.
  Reader(const std::filesystem::path& path, std::int64_t start, bool exact, std::int64_t late = 0) : reader_(Open(path)), clock_(Frames(start)), late_(late) {
    ComPtr<IMFMediaType> native;
    if (FAILED(reader_->GetNativeMediaType(kAudio, 0, &native))) throw FileError("no_sound");
    Check(reader_->SetStreamSelection(kAudio, TRUE), "unsupported");
    ComPtr<IMFMediaType> type;
    Check(MFCreateMediaType(&type), "unsupported");
    type->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Audio);
    type->SetGUID(MF_MT_SUBTYPE, MFAudioFormat_PCM);
    type->SetUINT32(MF_MT_AUDIO_BITS_PER_SAMPLE, 16);
    type->SetUINT32(MF_MT_AUDIO_NUM_CHANNELS, 2);
    type->SetUINT32(MF_MT_AUDIO_SAMPLES_PER_SECOND, static_cast<UINT32>(kRate));
    type->SetUINT32(MF_MT_AUDIO_BLOCK_ALIGNMENT, 4);
    type->SetUINT32(MF_MT_AUDIO_AVG_BYTES_PER_SECOND, static_cast<UINT32>(kRate * 4));
    Check(reader_->SetCurrentMediaType(kAudio, nullptr, type.Get()), "unsupported");
    // Saving decodes from the beginning, so its clock cannot be a guess after a jump.
    if (start > 0 && !exact) Move(reader_.Get(), std::max<std::int64_t>(0, start - kSecond / 10));
  }

  // False at the end. `stereo` may be empty while there is more.
  bool Next(std::vector<std::int16_t>& stereo) {
    stereo.clear();
    DWORD flags = 0;
    LONGLONG time = 0;
    ComPtr<IMFSample> sample;
    Check(reader_->ReadSample(kAudio, 0, nullptr, &flags, &time, &sample), "unsupported");
    if (flags & (MF_SOURCE_READERF_ERROR | MF_SOURCE_READERF_CURRENTMEDIATYPECHANGED)) throw FileError("unsupported");
    if (sample) {
      ComPtr<IMFMediaBuffer> buffer;
      Check(sample->ConvertToContiguousBuffer(&buffer), "unsupported");
      BYTE* data = nullptr;
      DWORD size = 0;
      Check(buffer->Lock(&data, nullptr, &size), "unsupported");
      stereo.resize(size / 4 * 2);
      std::memcpy(stereo.data(), data, stereo.size() * 2);
      buffer->Unlock();
      clock_.Place(Frames(time - late_), stereo);
      if (begins_ < 0) begins_ = time;
    }
    return !(flags & MF_SOURCE_READERF_ENDOFSTREAM);
  }

  // The first reported time, once something was read.
  [[nodiscard]] std::int64_t Begins() const { return std::max<std::int64_t>(0, begins_); }

 private:
  ComPtr<IMFSourceReader> reader_;
  FileClock clock_;
  std::int64_t late_ = 0, begins_ = -1;
};

struct MediaFile::Preview {
  Platform platform;
  std::unique_ptr<FileCleaner> cleaner;  // stays loaded while the file is open
  std::unique_ptr<Reader> reader;
  std::vector<std::int16_t> filtered, original, block;
  std::size_t used = 0;
  std::int64_t skip = 0;
  bool ended = false;
};

MediaFile::MediaFile(std::filesystem::path path, std::filesystem::path engine)
    : path_(std::move(path)), engine_(std::move(engine)), preview_(std::make_unique<Preview>()) {
  const auto reader = Open(path_);
  ComPtr<IMFMediaType> type;
  has_video_ = SUCCEEDED(reader->GetNativeMediaType(kVideo, 0, &type));
  if (has_video_) {
    GUID kind{};
    type->GetGUID(MF_MT_SUBTYPE, &kind);
    keeps_video_ = kind == MFVideoFormat_H264 || kind == MFVideoFormat_HEVC || kind == MFVideoFormat_MP4V;
  }
  PROPVARIANT length;
  PropVariantInit(&length);
  if (SUCCEEDED(reader->GetPresentationAttribute(static_cast<DWORD>(MF_SOURCE_READER_MEDIASOURCE), MF_PD_DURATION, &length)) && length.vt == VT_UI8)
    duration_ = static_cast<std::int64_t>(length.uhVal.QuadPart);
  PropVariantClear(&length);
  Reader sound(path_, 0, true);  // reports missing sound and missing decoders now
  if (duration_ <= 0) throw FileError("unsupported");
  if (const auto clock = SoundClock(path_)) {
    std::vector<std::int16_t> first;
    for (int i = 0; i < 16 && first.empty() && sound.Next(first); ++i) {}
    if (!first.empty()) sound_late_ = sound.Begins() - *clock;
  }
  if (!keeps_video_) return;
  if (const auto shown = FirstPicture(path_)) {
    // Pictures come in decoding order, so the earliest one is among the first few.
    const auto picture = Open(path_);
    Check(picture->SetStreamSelection(kVideo, TRUE), "unsupported");
    std::int64_t earliest = INT64_MAX;
    for (int i = 0; i < 32; ++i) {
      DWORD flags = 0;
      LONGLONG time = 0;
      ComPtr<IMFSample> sample;
      if (FAILED(picture->ReadSample(kVideo, 0, nullptr, &flags, &time, &sample)) || (flags & (MF_SOURCE_READERF_ERROR | MF_SOURCE_READERF_ENDOFSTREAM))) break;
      if (sample) earliest = std::min<std::int64_t>(earliest, time);
    }
    if (earliest != INT64_MAX) late_ = earliest - *shown;
  }
}

MediaFile::~MediaFile() = default;

std::int64_t MediaFile::VideoCut(std::int64_t time) const {
  if (!keeps_video_ || time <= 0) return std::max<std::int64_t>(0, time);
  const auto reader = Open(path_);
  Check(reader->SetStreamSelection(kVideo, TRUE), "unsupported");
  Move(reader.Get(), std::max<std::int64_t>(0, time + late_));
  DWORD flags = 0;
  LONGLONG at = 0;
  ComPtr<IMFSample> sample;
  Check(reader->ReadSample(kVideo, 0, nullptr, &flags, &at, &sample), "unsupported");
  at -= late_;
  return sample && at >= 0 && at <= time ? at : 0;
}

void MediaFile::Seek(std::int64_t time, FileMix mix) {
  auto& p = *preview_;
  time = std::clamp<std::int64_t>(time, 0, duration_);
  if (!p.cleaner) p.cleaner = std::make_unique<FileCleaner>(engine_);
  p.cleaner->Reset();
  p.cleaner->SetMix(mix.voice, mix.music, mix.background, mix.boost);
  // The engine follows the sound over time, so it hears a little before the start.
  const std::int64_t from = std::max<std::int64_t>(0, time - kSecond);
  p.reader = std::make_unique<Reader>(path_, from, false);
  p.skip = Frames(time) - Frames(from);
  p.filtered.clear();
  p.original.clear();
  p.used = 0;
  p.ended = false;
}

int MediaFile::Read(std::int16_t* filtered, std::int16_t* original, int frames) {
  auto& p = *preview_;
  if (!p.reader || frames <= 0) return 0;
  const auto wanted = static_cast<std::size_t>(frames);
  while (!p.ended && p.filtered.size() / 2 < p.used + static_cast<std::size_t>(p.skip) + wanted) {
    const bool more = p.reader->Next(p.block);
    p.cleaner->Push(p.block, p.filtered, p.original);
    if (!more) {
      p.cleaner->Finish(p.filtered, p.original);
      p.ended = true;
    }
  }
  p.used += static_cast<std::size_t>(p.skip);
  p.skip = 0;
  const std::size_t have = p.filtered.size() / 2, count = p.used >= have ? 0 : std::min(wanted, have - p.used);
  if (count) {
    std::copy_n(p.filtered.begin() + static_cast<std::ptrdiff_t>(p.used * 2), count * 2, filtered);
    std::copy_n(p.original.begin() + static_cast<std::ptrdiff_t>(p.used * 2), count * 2, original);
    p.used += count;
  }
  if (p.used > static_cast<std::size_t>(kRate)) {
    const auto drop = static_cast<std::ptrdiff_t>(p.used * 2);
    p.filtered.erase(p.filtered.begin(), p.filtered.begin() + drop);
    p.original.erase(p.original.begin(), p.original.begin() + drop);
    p.used = 0;
  }
  return static_cast<int>(count);
}

void MediaFile::Save(const std::filesystem::path& target, std::int64_t start, std::int64_t end, bool video, FileMix mix,
                     const std::function<bool(double)>& progress) const {
  if (SameFile(path_, target)) throw FileError("same_file");
  video = video && keeps_video_;
  end = std::clamp<std::int64_t>(end, 0, duration_);
  start = std::clamp<std::int64_t>(start, 0, end);
  if (video) start = VideoCut(start);
  const std::int64_t length = end - start;
  if (length <= 0) throw FileError("save_failed");

  std::error_code problem;
  const auto folder = target.parent_path();
  const auto space = std::filesystem::space(folder, problem);
  if (!problem) {
    const double part = static_cast<double>(length) / static_cast<double>(duration_);
    const auto size = video ? static_cast<double>(std::filesystem::file_size(path_, problem)) * part : 0.0;
    const double needed = size + static_cast<double>(length) / kSecond * kBytesPerSecond + 24.0 * 1024 * 1024;
    if (static_cast<double>(space.available) < needed) throw FileError("no_space");
  }

  // The chosen name appears only when the copy is complete.
  auto unfinished = target;
  unfinished += L".sukut-part";
  struct Cleanup {
    std::filesystem::path path;
    ~Cleanup() { std::error_code ignored; if (!path.empty()) std::filesystem::remove(path, ignored); }
  };

  const Platform platform;
  Cleanup cleanup{unfinished};
  FileCleaner cleaner(engine_);
  cleaner.SetMix(mix.voice, mix.music, mix.background, mix.boost);
  Reader sound(path_, start, true, sound_late_);
  std::int64_t first_picture = INT64_MAX;

  {
    ComPtr<IMFByteStream> bytes;
    Check(MFCreateFile(MF_ACCESSMODE_READWRITE, MF_OPENMODE_DELETE_IF_EXIST, MF_FILEFLAGS_NONE, unfinished.c_str(), &bytes), "save_failed");
    ComPtr<IMFAttributes> options;
    Check(MFCreateAttributes(&options, 2), "save_failed");
    options->SetGUID(MF_TRANSCODE_CONTAINERTYPE, MFTranscodeContainerType_MPEG4);
    options->SetUINT32(MF_SINK_WRITER_DISABLE_THROTTLING, TRUE);
    ComPtr<IMFSinkWriter> writer;
    Check(MFCreateSinkWriterFromURL(nullptr, bytes.Get(), options.Get(), &writer), "save_failed");

    DWORD sound_stream = 0, picture_stream = 0;
    ComPtr<IMFSourceReader> picture;
    if (video) {
      picture = Open(path_);
      Check(picture->SetStreamSelection(kVideo, TRUE), "unsupported");
      ComPtr<IMFMediaType> type;
      Check(picture->GetNativeMediaType(kVideo, 0, &type), "unsupported");
      Check(writer->AddStream(type.Get(), &picture_stream), "unsupported");
      Check(writer->SetInputMediaType(picture_stream, type.Get(), nullptr), "unsupported");
      if (start > 0) Move(picture.Get(), std::max<std::int64_t>(0, start + late_));
    }
    ComPtr<IMFMediaType> coded, plain;
    Check(MFCreateMediaType(&coded), "save_failed");
    coded->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Audio);
    coded->SetGUID(MF_MT_SUBTYPE, MFAudioFormat_AAC);
    coded->SetUINT32(MF_MT_AUDIO_BITS_PER_SAMPLE, 16);
    coded->SetUINT32(MF_MT_AUDIO_NUM_CHANNELS, 2);
    coded->SetUINT32(MF_MT_AUDIO_SAMPLES_PER_SECOND, static_cast<UINT32>(kRate));
    coded->SetUINT32(MF_MT_AUDIO_AVG_BYTES_PER_SECOND, kBytesPerSecond);
    Check(writer->AddStream(coded.Get(), &sound_stream), "save_failed");
    Check(MFCreateMediaType(&plain), "save_failed");
    plain->SetGUID(MF_MT_MAJOR_TYPE, MFMediaType_Audio);
    plain->SetGUID(MF_MT_SUBTYPE, MFAudioFormat_PCM);
    plain->SetUINT32(MF_MT_AUDIO_BITS_PER_SAMPLE, 16);
    plain->SetUINT32(MF_MT_AUDIO_NUM_CHANNELS, 2);
    plain->SetUINT32(MF_MT_AUDIO_SAMPLES_PER_SECOND, static_cast<UINT32>(kRate));
    plain->SetUINT32(MF_MT_AUDIO_BLOCK_ALIGNMENT, 4);
    plain->SetUINT32(MF_MT_AUDIO_AVG_BYTES_PER_SECOND, static_cast<UINT32>(kRate * 4));
    Check(writer->SetInputMediaType(sound_stream, plain.Get(), nullptr), "save_failed");
    Check(writer->BeginWriting(), "save_failed");

    const auto send_sound = [&](std::span<const std::int16_t> stereo, std::int64_t at) {
      ComPtr<IMFMediaBuffer> buffer;
      const auto size = static_cast<DWORD>(stereo.size_bytes());
      Check(MFCreateMemoryBuffer(size, &buffer), "save_failed");
      BYTE* data = nullptr;
      Check(buffer->Lock(&data, nullptr, nullptr), "save_failed");
      std::memcpy(data, stereo.data(), size);
      buffer->Unlock();
      buffer->SetCurrentLength(size);
      ComPtr<IMFSample> sample;
      Check(MFCreateSample(&sample), "save_failed");
      sample->AddBuffer(buffer.Get());
      sample->SetSampleTime(Time(at));
      sample->SetSampleDuration(Time(at + static_cast<std::int64_t>(stereo.size() / 2)) - Time(at));
      Check(writer->WriteSample(sound_stream, sample.Get()), "save_failed");
    };

    // Pictures are stored in decoding order. Not every file says when each one is decoded (MKV
    // never does) and the writer loses pictures without that time, so it is worked out here:
    // the n-th picture is decoded at the n-th smallest time, moved so that none is shown too early.
    struct Shot { ComPtr<IMFSample> sample; std::int64_t time; };
    constexpr std::size_t kAhead = 40;  // more than any video reorders
    std::deque<Shot> ahead;
    std::priority_queue<std::int64_t, std::vector<std::int64_t>, std::greater<>> times;
    std::int64_t reorder = -1, decoded = -1;
    bool picture_done = !video;
    const std::int64_t begin = start + late_, stop = end + late_;  // on Media Foundation's clock
    const auto fill = [&] {
      // One after the end is kept back until an earlier one shows it is needed.
      std::vector<Shot> held;
      while (!picture_done && ahead.size() < kAhead) {
        DWORD flags = 0;
        LONGLONG time = 0;
        ComPtr<IMFSample> sample;
        Check(picture->ReadSample(kVideo, 0, nullptr, &flags, &time, &sample), "unsupported");
        if (flags & MF_SOURCE_READERF_ERROR) throw FileError("unsupported");
        if (flags & MF_SOURCE_READERF_ENDOFSTREAM) picture_done = true;
        if (!sample) continue;
        UINT32 clean = 0;
        sample->GetUINT32(MFSampleExtension_CleanPoint, &clean);
        if (time >= stop + kSecond || (time >= stop && clean)) { picture_done = true; break; }
        if (time < begin) continue;  // belongs to the picture before the cut
        held.push_back({sample, time - begin});
        if (time >= stop) continue;
        for (Shot& shot : held) { times.push(shot.time); ahead.push_back(std::move(shot)); }
        held.clear();
      }
    };
    const auto send_picture = [&](std::int64_t until) {
      for (;;) {
        fill();
        if (ahead.empty()) return;
        if (reorder < 0) {
          auto sorted = times;
          for (const Shot& shot : ahead) { reorder = std::max(reorder, sorted.top() - shot.time); sorted.pop(); }
          reorder = std::max<std::int64_t>(reorder, 0);
          first_picture = times.top();
        }
        if (times.top() > until) return;
        const Shot shot = ahead.front();
        // The writer's clock can't begin before zero, so everything is `reorder` later there.
        decoded = std::min(std::max(times.top(), decoded + 1), shot.time + reorder);
        shot.sample->SetSampleTime(shot.time + reorder);
        shot.sample->SetUINT64(MFSampleExtension_DecodeTimestamp, static_cast<UINT64>(decoded));
        Check(writer->WriteSample(picture_stream, shot.sample.Get()), "save_failed");
        ahead.pop_front();
        times.pop();
      }
    };

    const std::int64_t total = Frames(length);
    std::int64_t taken = 0, sent = 0;
    std::vector<std::int16_t> block, filtered, original;
    for (bool more = true; more;) {
      if (progress && !progress(std::min(0.99, static_cast<double>(sent) / static_cast<double>(total)))) throw FileError("cancelled");
      more = sound.Next(block);
      const auto room = static_cast<std::size_t>(total - taken) * 2;
      if (block.size() >= room) { block.resize(room); more = false; }
      taken += static_cast<std::int64_t>(block.size() / 2);
      cleaner.Push(block, filtered, original);
      if (!more) cleaner.Finish(filtered, original);
      original.clear();
      if (filtered.size() < 9600 && more) continue;
      if (!filtered.empty()) {
        send_sound(filtered, sent);
        sent += static_cast<std::int64_t>(filtered.size() / 2);
        filtered.clear();
        send_picture(Time(sent));
      }
    }
    if (!sent) throw FileError("no_sound");
    send_picture(INT64_MAX);
    Check(writer->Finalize(), "save_failed");
  }
  // The writer moves videos with B-frames later by a few pictures. The copy says so, as other programs do.
  if (first_picture != INT64_MAX) ShowFirstPictureAt(unfinished, first_picture, length);
  if (progress && !progress(1.0)) throw FileError("cancelled");
  if (!MoveFileExW(unfinished.c_str(), target.c_str(), MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH))
    Fail(HRESULT_FROM_WIN32(GetLastError()), "save_failed");
  cleanup.path.clear();
}

}  // namespace cleanwave
