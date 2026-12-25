#include "media/FilterElement.h"

#include <cstring>
#include <optional>

namespace sukut::media {
namespace {

constexpr int kRate = 48000;
constexpr const char* kIn = "audio/x-raw,format=S16LE,rate=48000,channels=2,layout=interleaved";
constexpr const char* kOut = "audio/x-raw,format=S32LE,rate=48000,channels=2,layout=interleaved";

struct Filter {
  std::shared_ptr<FilterState> state;
  std::unique_ptr<cleanwave::FileCleaner> cleaner;
  std::optional<cleanwave::FileClock> clock;
  GstSegment segment;
  std::int64_t next = 0;  // the frame the next output begins with
  std::vector<std::int16_t> input, filtered, original;
};

struct Element { GstElement parent; GstPad *sink, *src; Filter* filter; };
struct ElementClass { GstElementClass parent; };
G_DEFINE_TYPE(Element, sukut_file_filter, GST_TYPE_ELEMENT)

std::int64_t FrameOf(GstClockTime time) { return static_cast<std::int64_t>(gst_util_uint64_scale_round(time, kRate, GST_SECOND)); }
GstClockTime TimeOf(std::int64_t frame) { return gst_util_uint64_scale(static_cast<guint64>(frame), GST_SECOND, kRate); }

void Forget(Filter& f) {
  f.clock.reset();
  f.filtered.clear();
  f.original.clear();
  if (f.cleaner) f.cleaner->Reset();
}

GstFlowReturn Emit(Element* self) {
  Filter& f = *self->filter;
  const std::size_t samples = f.filtered.size();
  if (samples == 0) return GST_FLOW_OK;
  GstBuffer* buffer = gst_buffer_new_allocate(nullptr, samples * 4, nullptr);
  GstMapInfo map;
  gst_buffer_map(buffer, &map, GST_MAP_WRITE);
  auto* out = reinterpret_cast<std::uint32_t*>(map.data);
  for (std::size_t i = 0; i < samples; ++i)
    out[i] = static_cast<std::uint32_t>(static_cast<std::uint16_t>(f.original[i])) << 16 | static_cast<std::uint16_t>(f.filtered[i]);
  gst_buffer_unmap(buffer, &map);
  const auto end = f.next + static_cast<std::int64_t>(samples / 2);
  GST_BUFFER_PTS(buffer) = TimeOf(f.next);
  GST_BUFFER_DURATION(buffer) = TimeOf(end) - TimeOf(f.next);
  f.next = end;
  f.filtered.clear();
  f.original.clear();
  return gst_pad_push(self->src, buffer);
}

// Takes the sound in f.input, which begins at `frame`.
GstFlowReturn Take(Element* self, std::int64_t frame) {
  Filter& f = *self->filter;
  if (!f.cleaner) {
    try { f.cleaner = std::make_unique<cleanwave::FileCleaner>(f.state->engine); }
    catch (const std::exception&) {
      GST_ELEMENT_ERROR(self, LIBRARY, INIT, ("The engine could not start"), (nullptr));
      return GST_FLOW_ERROR;
    }
  }
  if (!f.clock) {
    f.next = GST_CLOCK_TIME_IS_VALID(f.segment.start) ? FrameOf(f.segment.start) : 0;
    f.clock.emplace(f.next);
    const std::lock_guard hold(f.state->mix_lock);
    f.cleaner->SetMix(f.state->mix.voice, f.state->mix.music, f.state->mix.background, f.state->mix.boost);
  }
  if (!f.clock->Place(frame, f.input)) return GST_FLOW_OK;
  f.cleaner->Push(f.input, f.filtered, f.original);
  return Emit(self);
}

GstFlowReturn Chain(GstPad*, GstObject* parent, GstBuffer* buffer) {
  auto* self = reinterpret_cast<Element*>(parent);
  Filter& f = *self->filter;
  GstMapInfo map;
  if (!gst_buffer_map(buffer, &map, GST_MAP_READ)) { gst_buffer_unref(buffer); return GST_FLOW_ERROR; }
  f.input.resize(map.size / 4 * 2);
  std::memcpy(f.input.data(), map.data, f.input.size() * 2);
  const std::int64_t frame = GST_BUFFER_PTS_IS_VALID(buffer) ? FrameOf(GST_BUFFER_PTS(buffer)) : f.clock ? f.clock->Next() : FrameOf(f.segment.start);
  gst_buffer_unmap(buffer, &map);
  gst_buffer_unref(buffer);
  return Take(self, frame);
}

void Drain(Element* self) {
  Filter& f = *self->filter;
  if (!f.cleaner || !f.clock) return;
  f.cleaner->Finish(f.filtered, f.original);
  Emit(self);
}

gboolean Event(GstPad* pad, GstObject* parent, GstEvent* event) {
  auto* self = reinterpret_cast<Element*>(parent);
  Filter& f = *self->filter;
  switch (GST_EVENT_TYPE(event)) {
    case GST_EVENT_CAPS: {
      gst_event_unref(event);
      GstCaps* caps = gst_caps_from_string(kOut);
      const gboolean sent = gst_pad_push_event(self->src, gst_event_new_caps(caps));
      gst_caps_unref(caps);
      return sent;
    }
    case GST_EVENT_SEGMENT:
      Drain(self);
      Forget(f);
      gst_event_copy_segment(event, &f.segment);
      break;
    case GST_EVENT_FLUSH_STOP: Forget(f); break;
    case GST_EVENT_EOS: Drain(self); break;
    case GST_EVENT_GAP: {
      // Silence in the recording, for example before its sound begins.
      GstClockTime time = 0, length = 0;
      gst_event_parse_gap(event, &time, &length);
      gst_event_unref(event);
      if (!GST_CLOCK_TIME_IS_VALID(length) || length > 10 * GST_SECOND) return TRUE;  // the next sound fills it
      f.input.assign(static_cast<std::size_t>(FrameOf(time + length) - FrameOf(time)) * 2, 0);
      Take(self, FrameOf(time));
      return TRUE;
    }
    default: break;
  }
  return gst_pad_event_default(pad, parent, event);
}

void Finalize(GObject* object) {
  delete reinterpret_cast<Element*>(object)->filter;
  G_OBJECT_CLASS(sukut_file_filter_parent_class)->finalize(object);
}

void sukut_file_filter_class_init(ElementClass* type) {
  G_OBJECT_CLASS(type)->finalize = Finalize;
  auto* element = GST_ELEMENT_CLASS(type);
  gst_element_class_set_static_metadata(element, "Sukut file filter", "Filter/Audio", "Filters a recording", "Sukut");
  GstCaps* in = gst_caps_from_string(kIn);
  GstCaps* out = gst_caps_from_string(kOut);
  gst_element_class_add_pad_template(element, gst_pad_template_new("sink", GST_PAD_SINK, GST_PAD_ALWAYS, in));
  gst_element_class_add_pad_template(element, gst_pad_template_new("src", GST_PAD_SRC, GST_PAD_ALWAYS, out));
  gst_caps_unref(in);
  gst_caps_unref(out);
}

void sukut_file_filter_init(Element* self) {
  self->filter = new Filter;
  gst_segment_init(&self->filter->segment, GST_FORMAT_TIME);
  auto* type = GST_ELEMENT_GET_CLASS(self);
  self->sink = gst_pad_new_from_template(gst_element_class_get_pad_template(type, "sink"), "sink");
  self->src = gst_pad_new_from_template(gst_element_class_get_pad_template(type, "src"), "src");
  gst_pad_set_chain_function(self->sink, Chain);
  gst_pad_set_event_function(self->sink, Event);
  gst_pad_use_fixed_caps(self->src);
  gst_element_add_pad(GST_ELEMENT(self), self->sink);
  gst_element_add_pad(GST_ELEMENT(self), self->src);
}

}  // namespace

GstElement* NewFilterElement(std::shared_ptr<FilterState> state) {
  auto* self = static_cast<Element*>(g_object_new(sukut_file_filter_get_type(), nullptr));
  self->filter->state = std::move(state);
  return GST_ELEMENT(self);
}

void ChooseSound(GstPad* pad, std::shared_ptr<FilterState> state) {
  gst_pad_add_probe(pad, GST_PAD_PROBE_TYPE_BUFFER, +[](GstPad*, GstPadProbeInfo* info, gpointer data) {
    const bool original = (*static_cast<std::shared_ptr<FilterState>*>(data))->original;
    GstBuffer* buffer = gst_buffer_make_writable(GST_PAD_PROBE_INFO_BUFFER(info));
    GST_PAD_PROBE_INFO_DATA(info) = buffer;
    GstMapInfo map;
    if (!gst_buffer_map(buffer, &map, GST_MAP_READWRITE)) return GST_PAD_PROBE_DROP;
    auto* sample = reinterpret_cast<std::uint32_t*>(map.data);
    for (gsize i = 0; i < map.size / 4; ++i) sample[i] = original ? sample[i] & 0xffff0000u : sample[i] << 16;
    gst_buffer_unmap(buffer, &map);
    return GST_PAD_PROBE_OK;
  }, new std::shared_ptr<FilterState>(std::move(state)), +[](gpointer data) { delete static_cast<std::shared_ptr<FilterState>*>(data); });
}

}  // namespace sukut::media
