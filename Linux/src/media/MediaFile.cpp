#include "media/MediaFile.h"

#include <algorithm>
#include <array>
#include <cinttypes>
#include <cmath>
#include <cstring>
#include <deque>
#include <mutex>
#include <set>
#include <span>
#include <thread>

#include <gst/app/gstappsink.h>
#include <gst/app/gstappsrc.h>
#include <gst/gst.h>
#include <gst/pbutils/pbutils.h>
#include <gst/video/video.h>
#include <sys/xattr.h>

#include "file/FileCleaner.h"
#include "media/FilterElement.h"

namespace sukut::media {
namespace fs = std::filesystem;
namespace {

constexpr int kRate = 48000;
constexpr const char* kPcm = "audio/x-raw,format=S16LE,rate=48000,channels=2,layout=interleaved";
// FFmpeg's AAC encoder puts 1024 frames of its own before the sound.
constexpr std::int64_t kAacDelay = 1024;

struct Unref { void operator()(gpointer object) const { gst_object_unref(object); } };
using Element = std::unique_ptr<GstElement, Unref>;
struct SampleUnref { void operator()(GstSample* sample) const { gst_sample_unref(sample); } };
using Sample = std::unique_ptr<GstSample, SampleUnref>;
struct MessageUnref { void operator()(GstMessage* message) const { gst_message_unref(message); } };
using Message = std::unique_ptr<GstMessage, MessageUnref>;

void Start() {
  static std::once_flag once;
  static bool started = false;
  std::call_once(once, [] { started = gst_init_check(nullptr, nullptr, nullptr); });
  if (!started) throw FileError("unsupported");
}

std::int64_t FrameOf(std::int64_t time) { return static_cast<std::int64_t>(gst_util_uint64_scale_round(static_cast<guint64>(std::max<std::int64_t>(time, 0)), kRate, GST_SECOND)); }
std::int64_t TimeOf(std::int64_t frame) { return static_cast<std::int64_t>(gst_util_uint64_scale(static_cast<guint64>(frame), GST_SECOND, kRate)); }

bool Have(const char* name) {
  GstElementFactory* factory = gst_element_factory_find(name);
  if (factory) gst_object_unref(factory);
  return factory != nullptr;
}
GstElement* Make(const char* name) {
  GstElement* element = gst_element_factory_make(name, nullptr);
  if (!element) throw FileError("unsupported");
  return element;
}
void SetCaps(GstElement* element, const char* text) {
  GstCaps* caps = gst_caps_from_string(text);
  g_object_set(element, "caps", caps, nullptr);
  gst_caps_unref(caps);
}
// Adds the elements to `bin`, links them in order and returns the first one.
GstElement* Chain(GstElement* bin, std::initializer_list<GstElement*> parts) {
  GstElement* previous = nullptr;
  for (GstElement* part : parts) {
    gst_bin_add(GST_BIN(bin), part);
    if (previous && !gst_element_link(previous, part)) throw FileError("unsupported");
    previous = part;
  }
  return *parts.begin();
}

std::string ReasonOf(GstMessage* message, bool writing) {
  GError* error = nullptr;
  gst_message_parse_error(message, &error, nullptr);
  std::string reason = writing ? "save_failed" : "unsupported";
  if (g_error_matches(error, GST_RESOURCE_ERROR, GST_RESOURCE_ERROR_NO_SPACE_LEFT)) reason = "no_space";
  else if (g_error_matches(error, GST_STREAM_ERROR, GST_STREAM_ERROR_DECRYPT) || g_error_matches(error, GST_STREAM_ERROR, GST_STREAM_ERROR_DECRYPT_NOKEY)) reason = "protected";
  else if (!writing && (g_error_matches(error, GST_RESOURCE_ERROR, GST_RESOURCE_ERROR_NOT_FOUND) || g_error_matches(error, GST_RESOURCE_ERROR, GST_RESOURCE_ERROR_OPEN_READ))) reason = "unavailable";
  g_clear_error(&error);
  return reason;
}

// Pulls one stream of a file, as fast as it is wanted.
class Reader {
 public:
  Reader(const fs::path& path, bool video) : video_(video) {
    pipeline_.reset(gst_pipeline_new(nullptr));
    GstElement* source = Make("filesrc");
    g_object_set(source, "location", path.c_str(), nullptr);
    GstElement* parsed = Make("parsebin");
    Chain(pipeline_.get(), {source, parsed});
    sink_ = Make("appsink");
    g_object_set(sink_, "sync", FALSE, "max-buffers", 32u, "drop", FALSE, nullptr);
    if (!video) SetCaps(sink_, kPcm);
    gst_bin_add(GST_BIN(pipeline_.get()), sink_);
    g_signal_connect(parsed, "pad-added", G_CALLBACK(Added), this);
    gst_element_set_state(pipeline_.get(), GST_STATE_PAUSED);
    Settle();
  }
  ~Reader() { if (pipeline_) gst_element_set_state(pipeline_.get(), GST_STATE_NULL); }

  void Seek(std::int64_t time, GstSeekFlags flags) {
    if (!gst_element_seek_simple(pipeline_.get(), GST_FORMAT_TIME, static_cast<GstSeekFlags>(GST_SEEK_FLAG_FLUSH | flags), time)) throw FileError("unsupported");
    Settle();
  }
  Sample Next() {
    if (preroll_) {  // still paused after a seek
      preroll_ = false;
      gst_element_set_state(pipeline_.get(), GST_STATE_PLAYING);
    }
    while (true) {
      if (GstSample* sample = gst_app_sink_try_pull_sample(GST_APP_SINK(sink_), 200 * GST_MSECOND)) return Sample(sample);
      Check();
      if (gst_app_sink_is_eos(GST_APP_SINK(sink_))) return nullptr;
    }
  }
  // Waits until something was decoded.
  bool Works() { return Sample(gst_app_sink_try_pull_preroll(GST_APP_SINK(sink_), 10 * GST_SECOND)) != nullptr; }

 private:
  static void Added(GstElement*, GstPad* pad, gpointer data) {
    auto* self = static_cast<Reader*>(data);
    if (self->linked_) return;
    GstCaps* caps = gst_pad_get_current_caps(pad);
    if (!caps) caps = gst_pad_query_caps(pad, nullptr);
    const char* name = gst_structure_get_name(gst_caps_get_structure(caps, 0));
    const bool wanted = g_str_has_prefix(name, self->video_ ? "video/" : "audio/");
    std::string format = name;
    gst_caps_unref(caps);
    if (!wanted) return;
    self->linked_ = true;
    GstElement* bin = self->pipeline_.get();
    try {
      GstElement* first = nullptr;
      if (self->video_) {
        // MP4 wants H.264 and H.265 without start codes; the parser converts them.
        const char* parser = format == "video/x-h264" ? "h264parse" : format == "video/x-h265" ? "h265parse" : format == "video/x-av1" ? "av1parse" : format == "video/x-vp9" ? "vp9parse" : "identity";
        first = Make(parser);
        GstElement* shape = Make("capsfilter");
        if (format == "video/x-h264") SetCaps(shape, "video/x-h264,stream-format=avc,alignment=au");
        else if (format == "video/x-h265") SetCaps(shape, "video/x-h265,stream-format=hvc1,alignment=au");
        else if (format == "video/x-av1") SetCaps(shape, "video/x-av1,stream-format=obu-stream,alignment=tu");
        Chain(bin, {first, shape});
        gst_element_link(shape, self->sink_);
        gst_element_sync_state_with_parent(shape);
      } else {
        first = Make("decodebin");
        gst_bin_add(GST_BIN(bin), first);
        GstElement* change = Make("audioconvert");
        GstElement* rate = Make("audioresample");
        Chain(bin, {change, rate});
        gst_element_link(rate, self->sink_);
        gst_element_sync_state_with_parent(rate);
        gst_element_sync_state_with_parent(change);
        g_signal_connect(first, "pad-added", G_CALLBACK(+[](GstElement*, GstPad* decoded, gpointer to) {
          GstPad* in = gst_element_get_static_pad(GST_ELEMENT(to), "sink");
          if (!gst_pad_is_linked(in)) gst_pad_link(decoded, in);
          gst_object_unref(in);
        }), change);
      }
      GstPad* in = gst_element_get_static_pad(first, "sink");
      gst_pad_link(pad, in);
      gst_object_unref(in);
      gst_element_sync_state_with_parent(first);
    } catch (const FileError&) {
      GST_ELEMENT_ERROR(bin, CORE, MISSING_PLUGIN, ("A media feature is missing"), (nullptr));
    }
  }
  void Settle() {
    for (int i = 0; i < 100; ++i) {
      const auto change = gst_element_get_state(pipeline_.get(), nullptr, nullptr, 200 * GST_MSECOND);
      Check();
      if (change == GST_STATE_CHANGE_FAILURE) break;
      if (change != GST_STATE_CHANGE_ASYNC) { preroll_ = true; return; }
    }
    throw FileError("unsupported");
  }
  void Check() {
    GstBus* bus = gst_element_get_bus(pipeline_.get());
    const Message message(gst_bus_pop_filtered(bus, GST_MESSAGE_ERROR));
    gst_object_unref(bus);
    if (message) throw FileError(ReasonOf(message.get(), false));
  }

  Element pipeline_;
  GstElement* sink_ = nullptr;
  bool video_, linked_ = false, preroll_ = false;
};

constexpr std::int64_t kNever = G_MININT64;
// Where a time stamp belongs in the file. It can lie before the place that was asked for.
std::int64_t Shown(GstSample* sample, GstClockTime time) {
  if (!GST_CLOCK_TIME_IS_VALID(time)) return kNever;
  guint64 at = 0;
  const int sign = gst_segment_to_stream_time_full(gst_sample_get_segment(sample), GST_FORMAT_TIME, time, &at);
  return sign == 0 ? kNever : sign < 0 ? -static_cast<std::int64_t>(at) : static_cast<std::int64_t>(at);
}

// Pictures in decoding order, still encoded, beginning with one that needs no earlier one.
class Pictures {
 public:
  struct One { Sample sample; std::int64_t shown = 0, order = 0; bool key = false; };

  Pictures(const fs::path& path, std::int64_t origin) : reader_(path, true), origin_(origin) {}

  // Finds the last cut at or before `time`. Some files jump only roughly, so this looks further back when needed.
  std::int64_t Cut(std::int64_t time) {
    for (const std::int64_t back : {0, 2, 10, 60, 100000}) {
      const std::int64_t from = std::max<std::int64_t>(time - back * GST_SECOND, 0);
      Go(from);
      std::int64_t cut = kNever;
      while (const Sample sample = reader_.Next()) {
        const One one = Look(sample.get());
        if (one.shown == kNever) continue;
        if (one.key && one.shown <= time) cut = one.shown;
        if ((one.order == kNever ? one.shown : one.order) > time) break;
      }
      if (cut != kNever || from == 0) return std::max<std::int64_t>(cut, 0);
    }
    return 0;
  }
  // Continues from a place that Cut gave.
  void Start(std::int64_t cut) {
    for (const std::int64_t back : {0, 2, 10, 60, 100000}) {
      const std::int64_t from = std::max<std::int64_t>(cut - back * GST_SECOND, 0);
      if (from > 0 || back > 0) Go(from);
      while (Sample sample = reader_.Next()) {
        One one = Look(sample.get());
        if (one.shown == kNever) continue;
        if (one.key && (from == 0 && cut == 0 ? true : one.shown >= cut - GST_MSECOND)) {
          if (from > 0 && one.shown > cut + GST_MSECOND) break;  // landed behind it
          one.sample = std::move(sample);
          ordered_ = one.order != kNever;
          ahead_.push_back(std::move(one));
          Order();
          return;
        }
      }
      if (from == 0) return;
    }
  }
  bool Next(One& out) {
    if (ahead_.empty()) return false;
    out = std::move(ahead_.front());
    ahead_.pop_front();
    if (!ordered_) {
      out.order = std::min(*times_.begin() - delay_, out.shown);
      times_.erase(times_.begin());
    }
    Fill();
    return true;
  }

 private:
  void Go(std::int64_t time) {
    reader_.Seek(time + origin_, static_cast<GstSeekFlags>(GST_SEEK_FLAG_KEY_UNIT | GST_SEEK_FLAG_SNAP_BEFORE));
  }
  One Look(GstSample* sample) const {
    GstBuffer* buffer = gst_sample_get_buffer(sample);
    One one;
    one.shown = Shown(sample, GST_BUFFER_PTS_IS_VALID(buffer) ? GST_BUFFER_PTS(buffer) : GST_BUFFER_DTS(buffer));
    one.order = Shown(sample, GST_BUFFER_DTS(buffer));
    if (one.shown != kNever) one.shown -= origin_;
    if (one.order != kNever) one.order -= origin_;
    one.key = !GST_BUFFER_FLAG_IS_SET(buffer, GST_BUFFER_FLAG_DELTA_UNIT);
    return one;
  }
  // Matroska keeps no decoding times, but MP4 needs them. The n-th picture is
  // decoded at the n-th shown time, early enough for the one that waits longest.
  void Order() {
    Fill();
    if (ordered_) return;
    std::multiset<std::int64_t> sorted = times_;
    for (const One& one : ahead_) { delay_ = std::max(delay_, *sorted.begin() - one.shown); sorted.erase(sorted.begin()); }
  }
  void Fill() {
    if (!ended_ && ordered_ && !ahead_.empty()) return;
    if (!ordered_ && times_.empty()) for (const One& one : ahead_) times_.insert(one.shown);
    while (!ended_ && ahead_.size() < (ordered_ ? 1u : 40u)) {
      Sample sample = reader_.Next();
      if (!sample) { ended_ = true; break; }
      One one = Look(sample.get());
      if (one.shown == kNever) continue;
      if (one.order == kNever) one.order = one.shown;
      if (!ordered_) times_.insert(one.shown);
      one.sample = std::move(sample);
      ahead_.push_back(std::move(one));
    }
  }

  Reader reader_;
  std::int64_t origin_, delay_ = 0;
  bool ordered_ = true, ended_ = false;
  std::deque<One> ahead_;
  std::multiset<std::int64_t> times_;
};

// Sound from one place to another, filtered in order and cut to the frame.
class FilteredSound {
 public:
  FilteredSound(const MediaFile& file, std::int64_t start, std::int64_t end, FileMix mix)
      : reader_(file.Path(), false), cleaner_(file.Engine()), origin_(file.Origin()), clock_(FrameOf(start)), left_(FrameOf(end) - FrameOf(start)) {
    cleaner_.SetMix(mix.voice, mix.music, mix.background, mix.boost);
    if (start > 0) reader_.Seek(start + origin_, GST_SEEK_FLAG_ACCURATE);
  }
  // Appends the next part. Returns false at the end.
  bool Next(std::vector<std::int16_t>& filtered, std::vector<std::int16_t>& original) {
    if (left_ <= 0) return false;
    const Sample sample = reader_.Next();
    if (!sample) { left_ = 0; cleaner_.Finish(filtered, original); return !filtered.empty(); }
    GstBuffer* buffer = gst_sample_get_buffer(sample.get());
    std::vector<std::int16_t> sound(gst_buffer_get_size(buffer) / 4 * 2);
    gst_buffer_extract(buffer, 0, sound.data(), sound.size() * 2);
    const std::int64_t time = Shown(sample.get(), GST_BUFFER_PTS(buffer));
    if (time != kNever && time < origin_ && origin_ > 0) return true;
    if (!clock_.Place(time == kNever ? clock_.Next() : FrameOf(time - origin_), sound)) return true;
    if (static_cast<std::int64_t>(sound.size() / 2) > left_) sound.resize(static_cast<std::size_t>(left_) * 2);
    left_ -= static_cast<std::int64_t>(sound.size() / 2);
    cleaner_.Push(sound, filtered, original);
    if (left_ == 0) cleaner_.Finish(filtered, original);
    return true;
  }

 private:
  Reader reader_;
  cleanwave::FileCleaner cleaner_;
  std::int64_t origin_;
  cleanwave::FileClock clock_;
  std::int64_t left_;
};

bool FitsMp4(const std::string& format) { return format == "video/x-h264" || format == "video/x-h265" || format == "video/mpeg" || format == "video/x-av1"; }
bool FitsMatroska(const std::string& format) { return FitsMp4(format) || format == "video/x-vp8" || format == "video/x-vp9" || format == "video/x-theora"; }
bool HaveAac() { return Have("avenc_aac") && Have("aacparse") && Have("mp4mux"); }

std::string HostPath(const fs::path& path) {
  // Flatpak's file chooser gives the same file under different names.
  char text[4096];
  const auto length = ::getxattr(path.c_str(), "user.document-portal.host-path", text, sizeof text);
  return length > 0 ? std::string(text, static_cast<std::size_t>(length)).c_str() : std::string();
}
bool SameFile(const fs::path& a, const fs::path& b) {
  std::error_code code;
  if (fs::equivalent(a, b, code)) return true;
  const std::string first = HostPath(a);
  return !first.empty() && first == HostPath(b);
}

}  // namespace

void WarmUp() {
  static std::once_flag once;
  std::call_once(once, [] { std::thread([] { try { Start(); } catch (const FileError&) {} }).detach(); });
}

MediaFile::MediaFile(fs::path path, fs::path engine) : path_(std::move(path)), engine_(std::move(engine)) {
  Start();
  std::error_code code;
  if (!fs::is_regular_file(path_, code)) throw FileError("unavailable");
  GError* error = nullptr;
  gchar* uri = gst_filename_to_uri(path_.c_str(), &error);
  g_clear_error(&error);
  GstDiscoverer* discoverer = gst_discoverer_new(20 * GST_SECOND, &error);
  if (!uri || !discoverer) { g_free(uri); g_clear_error(&error); throw FileError("unavailable"); }
  GstDiscovererInfo* info = gst_discoverer_discover_uri(discoverer, uri, &error);
  g_clear_error(&error);
  g_object_unref(discoverer);
  g_free(uri);
  if (!info) throw FileError("unsupported");
  std::string reason, container;
  if (GstDiscovererStreamInfo* outer = gst_discoverer_info_get_stream_info(info)) {
    if (GstCaps* caps = gst_discoverer_stream_info_get_caps(outer)) {
      container = gst_structure_get_name(gst_caps_get_structure(caps, 0));
      gst_caps_unref(caps);
    }
    g_object_unref(outer);
  }
  const auto result = gst_discoverer_info_get_result(info);
  GList* sounds = gst_discoverer_info_get_audio_streams(info);
  GList* pictures = gst_discoverer_info_get_video_streams(info);
  for (GList* at = pictures; at && video_.empty(); at = at->next) {
    auto* one = static_cast<GstDiscovererVideoInfo*>(at->data);
    if (gst_discoverer_video_info_is_image(one)) continue;  // a cover, not a video
    if (GstCaps* caps = gst_discoverer_stream_info_get_caps(GST_DISCOVERER_STREAM_INFO(one))) {
      video_ = gst_structure_get_name(gst_caps_get_structure(caps, 0));
      gst_caps_unref(caps);
    }
  }
  duration_ = static_cast<std::int64_t>(gst_discoverer_info_get_duration(info));
  if (video_ == "application/x-cenc" || g_str_has_prefix(video_.c_str(), "application/x-webm-enc")) reason = "protected";
  else if (!sounds && !video_.empty()) reason = "no_sound";
  else if (!sounds || (result != GST_DISCOVERER_OK && result != GST_DISCOVERER_MISSING_PLUGINS)) reason = "unsupported";
  else if (duration_ <= 0) reason = "unsupported";
  gst_discoverer_stream_info_list_free(sounds);
  gst_discoverer_stream_info_list_free(pictures);
  g_object_unref(info);
  if (!reason.empty()) throw FileError(reason);
  keeps_video_ = (HaveAac() && FitsMp4(video_)) || (Have("matroskamux") && FitsMatroska(video_));
  // Shows a missing sound decoder now, not after pressing Play.
  Reader(path_, false).Works();
  if (container == "video/mpegts" || container == "video/mpeg") {
    // These begin at any time on their own clock. Ours begins with the first sound or picture.
    std::int64_t first = -1;
    for (const bool pictures_too : {false, true}) {
      if (pictures_too && video_.empty()) continue;
      Reader reader(path_, pictures_too);
      if (const Sample sample = reader.Next())
        if (const std::int64_t at = Shown(sample.get(), GST_BUFFER_PTS(gst_sample_get_buffer(sample.get()))); at != kNever && at >= 0 && (first < 0 || at < first)) first = at;
    }
    origin_ = std::max<std::int64_t>(first, 0);
  }
}
MediaFile::~MediaFile() = default;

std::string MediaFile::Ending(bool video) const {
  if (video) return HaveAac() && FitsMp4(video_) ? ".mp4" : ".mkv";
  return HaveAac() ? ".m4a" : ".opus";
}

std::int64_t MediaFile::VideoCut(std::int64_t time) const {
  if (!keeps_video_ || time <= 0) return std::max<std::int64_t>(time, 0);
  try {
    return Pictures(path_, origin_).Cut(time);
  } catch (const FileError&) { return 0; }
}

void MediaFile::Read(std::int64_t start, std::int64_t end, FileMix mix, std::vector<std::int16_t>& filtered, std::vector<std::int16_t>& original) const {
  FilteredSound sound(*this, start, end, mix);
  while (sound.Next(filtered, original)) {}
}

void MediaFile::Save(const fs::path& target, std::int64_t start, std::int64_t end, bool video, FileMix mix, const std::function<bool(double)>& progress) const {
  if (SameFile(path_, target)) throw FileError("same_file");
  video = video && keeps_video_;
  start = std::clamp<std::int64_t>(start, 0, duration_);
  end = std::clamp<std::int64_t>(end, start, duration_);
  if (video) start = VideoCut(start);
  const std::int64_t length = end - start;
  if (length <= 0) throw FileError("unsupported");

  std::error_code code;
  const auto space = fs::space(target.parent_path(), code);
  const double share = static_cast<double>(length) / static_cast<double>(duration_);
  const double wanted = 25e3 * static_cast<double>(length) / 1e9 + (video ? static_cast<double>(fs::file_size(path_, code)) * share : 0) + 2e6;
  if (!code && static_cast<double>(space.available) < wanted) throw FileError("no_space");

  fs::path part = target;
  part += ".sukut-part";
  const std::string ending = Ending(video);
  const bool aac = ending == ".mp4" || ending == ".m4a";
  // Removes the unfinished copy however this ends.
  struct Remove { fs::path path; ~Remove() { std::error_code ignored; if (!path.empty()) fs::remove(path, ignored); } } remove{part};

  Element pipeline(gst_pipeline_new(nullptr));
  struct Stop { GstElement* pipeline; ~Stop() { gst_element_set_state(pipeline, GST_STATE_NULL); } } stop{pipeline.get()};
  GstElement* mux = Make(aac ? "mp4mux" : ending == ".mkv" ? "matroskamux" : "oggmux");
  GstElement* file = Make("filesink");
  g_object_set(file, "location", part.c_str(), nullptr);
  if (aac) g_object_set(mux, "faststart", FALSE, nullptr);
  Chain(pipeline.get(), {mux, file});

  const auto feed = [&](const char* pad) {
    GstElement* source = Make("appsrc");
    g_object_set(source, "format", GST_FORMAT_TIME, "block", FALSE, "max-bytes", static_cast<guint64>(0), nullptr);
    GstElement* queue = Make("queue");
    g_object_set(queue, "max-size-time", static_cast<guint64>(0), "max-size-bytes", 0u, "max-size-buffers", 0u, nullptr);
    if (std::strcmp(pad, "video_%u") == 0) {
      g_object_set(source, "handle-segment-change", TRUE, nullptr);
      Chain(pipeline.get(), {source, queue});
    } else {
      SetCaps(source, kPcm);
      GstElement* encoder = Make(aac ? "avenc_aac" : "opusenc");
      g_object_set(encoder, "bitrate", 192000, nullptr);
      if (aac) Chain(pipeline.get(), {source, Make("audioconvert"), encoder, Make("aacparse"), queue});
      else Chain(pipeline.get(), {source, Make("audioconvert"), encoder, queue});
    }
    if (!gst_element_link_pads(queue, "src", mux, pad)) throw FileError("unsupported");
    return GST_APP_SRC(source);
  };
  GstAppSrc* picture = video ? feed("video_%u") : nullptr;
  GstAppSrc* voice = feed("audio_%u");
  const auto check = [&] {
    GstBus* bus = gst_element_get_bus(pipeline.get());
    const Message message(gst_bus_pop_filtered(bus, GST_MESSAGE_ERROR));
    gst_object_unref(bus);
    if (message) throw FileError(ReasonOf(message.get(), true));
  };
  if (gst_element_set_state(pipeline.get(), GST_STATE_PLAYING) == GST_STATE_CHANGE_FAILURE) { check(); throw FileError("save_failed"); }

  std::unique_ptr<Pictures> pictures;
  Pictures::One next;
  bool waiting = false;
  if (picture) {
    pictures = std::make_unique<Pictures>(path_, origin_);
    pictures->Start(start);
    waiting = pictures->Next(next);
    if (!waiting) throw FileError("unsupported");
  }
  // Decoding times can lie before the first picture, and GStreamer has no
  // negative times. So the pictures' clock begins at an hour.
  constexpr std::int64_t hour = 3600 * GST_SECOND;
  GstSegment place;
  gst_segment_init(&place, GST_FORMAT_TIME);
  place.start = place.position = static_cast<guint64>(hour);
  const auto push_pictures = [&](std::int64_t until) {
    while (waiting) {
      const std::int64_t shown = next.shown - start, order = next.order - start;
      if (order >= length) { waiting = false; break; }  // decoding order: nothing before the end is lost
      if (order > until) return;
      if (shown < length || !GST_BUFFER_FLAG_IS_SET(gst_sample_get_buffer(next.sample.get()), GST_BUFFER_FLAG_DROPPABLE)) {
        GstBuffer* buffer = gst_buffer_copy(gst_sample_get_buffer(next.sample.get()));
        GST_BUFFER_PTS(buffer) = static_cast<GstClockTime>(shown + hour);
        GST_BUFFER_DTS(buffer) = static_cast<GstClockTime>(std::max<std::int64_t>(order + hour, 0));
        GstSample* moved = gst_sample_new(buffer, gst_sample_get_caps(next.sample.get()), &place, nullptr);
        gst_buffer_unref(buffer);
        const auto flow = gst_app_src_push_sample(picture, moved);
        gst_sample_unref(moved);
        if (flow != GST_FLOW_OK) { check(); throw FileError("save_failed"); }
      }
      waiting = pictures->Next(next);
    }
    if (picture) { gst_app_src_end_of_stream(picture); picture = nullptr; }
  };

  FilteredSound sound(*this, start, end, mix);
  std::vector<std::int16_t> filtered, original;
  std::int64_t skip = aac ? kAacDelay : 0, sent = 0;
  const auto send = [&](std::span<const std::int16_t> pcm) {
    GstBuffer* buffer = gst_buffer_new_memdup(pcm.data(), pcm.size_bytes());
    const auto frames = static_cast<std::int64_t>(pcm.size() / 2);
    GST_BUFFER_PTS(buffer) = static_cast<GstClockTime>(TimeOf(sent));
    GST_BUFFER_DURATION(buffer) = static_cast<GstClockTime>(TimeOf(sent + frames) - TimeOf(sent));
    sent += frames;
    if (gst_app_src_push_buffer(voice, buffer) != GST_FLOW_OK) { check(); throw FileError("save_failed"); }
  };
  std::int64_t made = 0;
  bool more = true;
  while (more) {
    filtered.clear();
    original.clear();
    more = sound.Next(filtered, original);
    made += static_cast<std::int64_t>(filtered.size() / 2);
    std::span<const std::int16_t> pcm(filtered);
    if (skip > 0) {
      const auto cut = std::min<std::int64_t>(skip, static_cast<std::int64_t>(pcm.size() / 2));
      pcm = pcm.subspan(static_cast<std::size_t>(cut) * 2);
      skip -= cut;
    }
    if (!pcm.empty()) send(pcm);
    push_pictures(TimeOf(made));
    check();
    if (progress && !progress(std::min(.99, static_cast<double>(TimeOf(made)) / static_cast<double>(length)))) throw FileError("cancelled");
    // A slow disk: wait instead of filling the memory.
    while (gst_app_src_get_current_level_bytes(voice) > 8u << 20) { check(); g_usleep(20000); }
  }
  if (made == 0) throw FileError("no_sound");
  if (aac) send(std::vector<std::int16_t>(static_cast<std::size_t>(kAacDelay) * 2));  // the length stays the same
  gst_app_src_end_of_stream(voice);
  push_pictures(G_MAXINT64);

  GstBus* bus = gst_element_get_bus(pipeline.get());
  while (true) {
    const Message message(gst_bus_timed_pop_filtered(bus, 200 * GST_MSECOND, static_cast<GstMessageType>(GST_MESSAGE_ERROR | GST_MESSAGE_EOS)));
    if (message && GST_MESSAGE_TYPE(message.get()) == GST_MESSAGE_ERROR) { gst_object_unref(bus); throw FileError(ReasonOf(message.get(), true)); }
    if (message) break;
    if (progress && !progress(.99)) { gst_object_unref(bus); throw FileError("cancelled"); }
  }
  gst_object_unref(bus);
  gst_element_set_state(pipeline.get(), GST_STATE_NULL);
  fs::rename(part, target, code);
  if (code) throw FileError("save_failed");
  remove.path.clear();
  if (progress) progress(1);
}

// ----- playing --------------------------------------------------------------

struct Preview::Work : std::enable_shared_from_this<Preview::Work> {
  std::shared_ptr<MediaFile> file;
  std::shared_ptr<FilterState> state = std::make_shared<FilterState>();
  Events events;
  std::string output, sink;
  Element pipeline;
  guint watch = 0;
  bool wanted = false, busy = true, closed = false;
  std::int64_t pending = -1, target = 0;
  std::mutex lock;  // one picture waits for the main loop at most
  std::shared_ptr<Picture> picture;
  guint idle = 0;

  void Go(std::int64_t time) {
    target = time;
    if (busy) { pending = time; return; }  // a drag ends at its last place
    busy = true;
    pending = -1;
    if (!gst_element_seek_simple(pipeline.get(), GST_FORMAT_TIME, static_cast<GstSeekFlags>(GST_SEEK_FLAG_FLUSH | GST_SEEK_FLAG_ACCURATE), time + file->Origin())) busy = false;
  }
  void Close() {
    closed = true;
    if (watch) g_source_remove(watch);
    watch = 0;
    if (pipeline) gst_element_set_state(pipeline.get(), GST_STATE_NULL);
    const std::lock_guard hold(lock);
    if (idle) g_source_remove(idle);
    idle = 0;
    picture.reset();
  }
  static gboolean Bus(GstBus*, GstMessage* message, gpointer data) {
    const auto self = static_cast<Work*>(data)->shared_from_this();
    if (self->closed) return G_SOURCE_REMOVE;
    switch (GST_MESSAGE_TYPE(message)) {
      case GST_MESSAGE_ERROR: {
        const std::string reason = ReasonOf(message, false);
        gst_element_set_state(self->pipeline.get(), GST_STATE_NULL);
        self->wanted = false;
        if (self->events.failed) self->events.failed(reason);
        break;
      }
      case GST_MESSAGE_ASYNC_DONE:
        self->busy = false;
        if (self->pending >= 0) { self->Go(self->pending); break; }
        if (self->wanted) gst_element_set_state(self->pipeline.get(), GST_STATE_PLAYING);
        if (self->events.changed) self->events.changed();
        break;
      case GST_MESSAGE_EOS:
        self->wanted = false;
        self->target = self->file->Duration();
        gst_element_set_state(self->pipeline.get(), GST_STATE_PAUSED);
        if (self->events.changed) self->events.changed();
        break;
      default: break;
    }
    return G_SOURCE_CONTINUE;
  }
  static GstFlowReturn Take(GstAppSink* sink, GstSample* sample, gpointer data) {
    (void)sink;
    if (!sample) return GST_FLOW_OK;
    auto* self = static_cast<Work*>(data);
    GstVideoInfo info;
    GstVideoFrame frame;
    if (gst_video_info_from_caps(&info, gst_sample_get_caps(sample)) && gst_video_frame_map(&frame, &info, gst_sample_get_buffer(sample), GST_MAP_READ)) {
      auto picture = std::make_shared<Picture>();
      picture->width = info.width;
      picture->height = info.height;
      const auto row = static_cast<std::size_t>(info.width) * 4;
      picture->rgba.resize(row * static_cast<std::size_t>(info.height));
      for (int y = 0; y < info.height; ++y)
        std::memcpy(&picture->rgba[row * static_cast<std::size_t>(y)], static_cast<guint8*>(GST_VIDEO_FRAME_PLANE_DATA(&frame, 0)) + y * GST_VIDEO_FRAME_PLANE_STRIDE(&frame, 0), row);
      gst_video_frame_unmap(&frame);
      const std::lock_guard hold(self->lock);
      self->picture = std::move(picture);
      if (!self->idle && !self->closed) self->idle = g_idle_add(+[](gpointer pointer) -> gboolean {
        auto* w = static_cast<Work*>(pointer);
        std::shared_ptr<Picture> show;
        { const std::lock_guard hold_again(w->lock); show = std::move(w->picture); w->idle = 0; }
        if (show && !w->closed && w->events.picture) w->events.picture(std::move(show));
        return G_SOURCE_REMOVE;
      }, self);
    }
    gst_sample_unref(sample);
    return GST_FLOW_OK;
  }
  GstElement* Speaker() const {
    if (!sink.empty()) {
      GstElement* given = gst_parse_bin_from_description(sink.c_str(), TRUE, nullptr);
      if (!given) throw FileError("unsupported");
      return given;
    }
    if (!Have("pipewiresink")) return Make("autoaudiosink");
    GstElement* speaker = Make("pipewiresink");
    GstStructure* properties = gst_structure_new("props", "node.name", G_TYPE_STRING, kPreviewStream, "application.name", G_TYPE_STRING, "Sukut", "media.role", G_TYPE_STRING, "Movie", nullptr);
    if (!output.empty()) gst_structure_set(properties, "node.dont-reconnect", G_TYPE_STRING, "false", nullptr);
    g_object_set(speaker, "stream-properties", properties, "client-name", "Sukut", nullptr);
    gst_structure_free(properties);
    if (!output.empty()) g_object_set(speaker, "target-object", output.c_str(), nullptr);
    return speaker;
  }
  static void Added(GstElement*, GstPad* pad, gpointer data) {
    auto* self = static_cast<Work*>(data);
    gchar* text = gst_pad_get_name(pad);
    const std::string name = text;
    g_free(text);
    GstElement* bin = self->pipeline.get();
    try {
      std::vector<GstElement*> parts;
      if (name.rfind("audio", 0) == 0) {
        GstElement* shape = Make("capsfilter");
        SetCaps(shape, kPcm);
        GstElement* queue = Make("queue");  // filtering runs a little ahead of the speaker
        g_object_set(queue, "max-size-time", static_cast<guint64>(1500 * GST_MSECOND), "max-size-bytes", 0u, "max-size-buffers", 0u, nullptr);
        GstPad* out = gst_element_get_static_pad(queue, "src");
        ChooseSound(out, self->state);
        gst_object_unref(out);
        parts = {Make("audioconvert"), Make("audioresample"), shape, NewFilterElement(self->state), queue, Make("audioconvert"), Make("audioresample"), self->Speaker()};
      } else if (name.rfind("video", 0) == 0) {
        GstElement* shape = Make("capsfilter");
        SetCaps(shape, "video/x-raw,format=RGBA,pixel-aspect-ratio=1/1,width=[1,1280],height=[1,1280]");
        GstElement* show = Make("appsink");
        g_object_set(show, "sync", TRUE, "max-buffers", 2u, "drop", TRUE, nullptr);
        GstAppSinkCallbacks calls{};
        calls.new_preroll = [](GstAppSink* sink, gpointer to) { return Take(sink, gst_app_sink_pull_preroll(sink), to); };
        calls.new_sample = [](GstAppSink* sink, gpointer to) { return Take(sink, gst_app_sink_pull_sample(sink), to); };
        gst_app_sink_set_callbacks(GST_APP_SINK(show), &calls, self, nullptr);
        parts.push_back(Make("queue"));
        if (Have("videoflip")) {
          parts.push_back(Make("videoconvert"));
          GstElement* turn = Make("videoflip");
          gst_util_set_object_arg(G_OBJECT(turn), "video-direction", "auto");
          parts.push_back(turn);
        }
        parts.insert(parts.end(), {Make("videoconvertscale"), shape, show});
      } else return;
      GstElement* previous = nullptr;
      for (GstElement* part : parts) {
        gst_bin_add(GST_BIN(bin), part);
        if (previous) gst_element_link(previous, part);
        previous = part;
      }
      for (auto at = parts.rbegin(); at != parts.rend(); ++at) gst_element_sync_state_with_parent(*at);
      GstPad* in = gst_element_get_static_pad(parts.front(), "sink");
      gst_pad_link(pad, in);
      gst_object_unref(in);
    } catch (const FileError&) {
      GST_ELEMENT_ERROR(bin, CORE, MISSING_PLUGIN, ("A media feature is missing"), (nullptr));
    }
  }
};

Preview::Preview(std::shared_ptr<MediaFile> file, FileMix mix, const std::string& output, Events events, const std::string& sink) : work_(std::make_shared<Work>()) {
  Start();
  Work& w = *work_;
  w.state->engine = file->Engine();
  w.state->mix = mix;
  w.file = std::move(file);
  w.output = output;
  w.sink = sink;
  w.events = std::move(events);
  w.pipeline.reset(gst_pipeline_new("sukut-preview"));
  GstElement* source = Make("uridecodebin3");
  gchar* uri = gst_filename_to_uri(w.file->Path().c_str(), nullptr);
  g_object_set(source, "uri", uri, nullptr);
  g_free(uri);
  gst_bin_add(GST_BIN(w.pipeline.get()), source);
  g_signal_connect(source, "pad-added", G_CALLBACK(Work::Added), &w);
  GstBus* bus = gst_element_get_bus(w.pipeline.get());
  w.watch = gst_bus_add_watch(bus, Work::Bus, &w);
  gst_object_unref(bus);
  gst_element_set_state(w.pipeline.get(), GST_STATE_PAUSED);
}
Preview::~Preview() { work_->Close(); }

void Preview::Play() {
  work_->wanted = true;
  if (!work_->busy) gst_element_set_state(work_->pipeline.get(), GST_STATE_PLAYING);
}
void Preview::Pause() {
  if (!work_->wanted) return;
  work_->target = Position();
  work_->wanted = false;
  gst_element_set_state(work_->pipeline.get(), GST_STATE_PAUSED);
}
bool Preview::Playing() const { return work_->wanted; }
void Preview::Seek(std::int64_t time) { work_->Go(std::clamp<std::int64_t>(time, 0, work_->file->Duration())); }
std::int64_t Preview::Position() const {
  gint64 now = 0;
  if (!work_->wanted || work_->busy || !gst_element_query_position(work_->pipeline.get(), GST_FORMAT_TIME, &now)) return work_->target;
  return std::max<std::int64_t>(now - work_->file->Origin(), 0);
}
void Preview::SetOriginal(bool original) { work_->state->original = original; }
bool Preview::Original() const { return work_->state->original; }
void Preview::SetMix(FileMix mix) {
  {
    const std::lock_guard hold(work_->state->mix_lock);
    if (work_->state->mix == mix) return;
    work_->state->mix = mix;
  }
  Seek(Position());  // also replaces what was prepared with the old levels
}

// ----- names ----------------------------------------------------------------

std::filesystem::path FreeName(const std::filesystem::path& folder, const std::string& original, const std::string& ending) {
  const std::string stem = SuggestedName(original);
  std::error_code code;
  std::filesystem::path name = folder / (stem + ending);
  for (int i = 2; std::filesystem::symlink_status(name, code).type() != std::filesystem::file_type::not_found; ++i) name = folder / (stem + " (" + std::to_string(i) + ")" + ending);
  return name;
}

std::string SuggestedName(const std::string& original) {
  const auto trim = [](std::string text) {
    while (!text.empty() && text.back() == ' ') text.pop_back();
    while (!text.empty() && text.front() == ' ') text.erase(text.begin());
    return text;
  };
  std::string stem = trim(original);
  if (const auto dot = stem.rfind('.'); dot != std::string::npos && stem.size() - dot <= 6) stem = trim(stem.substr(0, dot));
  constexpr const char* mark = "– Sukut";
  if (const std::size_t n = std::strlen(mark); stem.size() >= n && stem.compare(stem.size() - n, n, mark) == 0) stem = trim(stem.substr(0, stem.size() - n));
  return (stem.empty() ? "Sukut" : stem) + " – Sukut";
}

std::string TimeText(std::int64_t time) {
  const long long seconds = std::max<std::int64_t>(time, 0) / GST_SECOND, h = seconds / 3600, m = seconds / 60 % 60, s = seconds % 60;
  char text[48];
  if (h > 0) std::snprintf(text, sizeof text, "%lld:%02lld:%02lld", h, m, s);
  else std::snprintf(text, sizeof text, "%lld:%02lld", m, s);
  return text;
}

}  // namespace sukut::media
