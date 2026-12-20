#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <span>

namespace cleanwave {
// Limit both channels together. End a falling ramp before the first sample
// whose headroom it would exceed. Never buffer another block for lookahead.
inline void ApplySukutGain(std::span<const std::int16_t> pcm, std::span<float> out, int db, float& gain) {
  const size_t frames = pcm.size()/2;
  if (!frames) return;
  constexpr float ceiling = .999f * 32768.f;
  const float requested = std::pow(10.f, std::clamp(db,0,20)/20.f);
  const auto peak = [&](size_t f) {
    return std::max(std::abs(int(pcm[2*f])), std::abs(int(pcm[2*f+1])));
  };
  int maximum = 0;
  for (size_t i=0;i<frames;++i) maximum=std::max(maximum,peak(i));
  const float target = maximum ? std::min(requested,ceiling/maximum) : requested;
  const float start = gain;
  const float end = target<start ? target : start+.08f*(target-start);
  size_t length=frames;
  if (target<start) {
    for (size_t i=0;i<length;++i) {
      const int p=peak(i);
      if (!p || p*start<=ceiling) continue;
      const float limit=ceiling/p;
      if(limit<=end) { length=i+1; break; }
      const float allowed=(i+1)*(start-end)/(start-limit);
      if (allowed<length) length=std::max(i+1,size_t(allowed));
    }
  }
  for (size_t i=0;i<frames;++i) {
    float g=i+1>=length ? end : start+(end-start)*(float(i+1)/float(length));
    out[2*i]=pcm[2*i]*(g/32768.f);
    out[2*i+1]=pcm[2*i+1]*(g/32768.f);
  }
  gain=end;
}
}
