#pragma once
#include <array>
#include <cstdint>
#include "model/SeparationModel.h"

namespace cleanwave {
// Learn a shared stereo mask on the penultimate hop of each cycle. Only
// the next eligible hop may use it. No waveform or phase is replayed.
class CpuMask {
 public:
  using Buffer = SeparationModel::SpectralBuffer;
  using Heads = SeparationModel::SourceHeads;
  enum class Step { Full, Learn, Reuse };

  Step Next(int level) {
    if (level!=level_ || level==0) { index_=0; level_=level; }
    const int period=level==1?16:level==2?10:level==3?6:0;
    if (!period) return Step::Full;
    if (++index_==period) { index_=0; return Step::Reuse; }
    return index_==period-1 ? Step::Learn : Step::Full;
  }
  void Learn(const Buffer& left,const Buffer& right,const Heads& heads) {
    for (size_t bin=0;bin<voice_.size();++bin) {
      float v=0,m=0,o=0;
      for (size_t k=2*bin;k<2*bin+2;++k) {
        const float vl=heads.voice_left[k],vr=heads.voice_right[k];
        const float ml=heads.music_left[k],mr=heads.music_right[k];
        const float ol=left[k]-vl-ml,orr=right[k]-vr-mr;
        v+=vl*vl+vr*vr; m+=ml*ml+mr*mr; o+=ol*ol+orr*orr;
      }
      const float total=v+m+o;
      voice_[bin]=total>0?v/total:0;
      music_[bin]=total>0?m/total:1;
    }
  }
  void Apply(const Buffer& input,Buffer& voice,Buffer& music) const {
    for (size_t k=0;k<input.size();++k) {
      voice[k]=input[k]*voice_[k/2];
      music[k]=input[k]*music_[k/2];
    }
  }
 private:
  std::array<float,std::tuple_size_v<Buffer>/2> voice_{},music_{};
  int index_=0,level_=0;
};
}
