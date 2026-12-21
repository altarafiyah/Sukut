// Run with an isolated XDG_CONFIG_HOME and the staged share/sukut/engine directory.
#include "host/HostSettings.h"
#include "realtime/RealtimeCleaner.h"
#include "live/AudioBuffering.h"
#include "audio/SukutGain.h"
#include <cassert>
#include <cmath>
#include <fstream>
#include <iostream>
int main(int argc,char** argv) {
  using namespace cleanwave;
  using sukut::host::HostSettings;
  if (argc!=2 || !getenv("XDG_CONFIG_HOME") || std::filesystem::exists(HostSettings::Path())) return 2;
  auto state=HostSettings::Load();
  assert(state.buffering==3 && state.cpu_saving==0);
  std::string error;
  assert(state.Save(error));
  std::ofstream(HostSettings::Path()) << R"({"Buffering":2,"PreferredMode":2,"AmplificationDb":8,"Output":"headset"})";
  state=HostSettings::Load();
  assert(state.buffering==2 && state.manual_buffering==2 && state.preferred_mode==2 && state.output=="headset" && state.amplification_db==8);
  state.compact=state.tint=true;state.animations=false;
  state.optimized_mix={true,-21,-21,-21}; state.amplification_db=20;
  for(int level : {0,1,4,2,3}) for(int cpu=0;cpu<=3;cpu++){
    state.buffering=level; state.cpu_saving=cpu;
    assert(state.Save(error)); state=HostSettings::Load();
    assert(state.buffering==level && state.cpu_saving==cpu && state.compact && state.tint && !state.animations);
    assert(state.optimized_mix.voice_db==-21 && state.optimized_mix.music_db==-21 && state.optimized_mix.background_db==-21 && state.amplification_db==20);
  }
  float gain=1;
  std::array<int16_t,1920> pcm{};
  std::array<float,1920> out{};
  for(int i=0;i<120;i++){
    pcm.fill(300);
    if(i%7==0) pcm[2*i]=-32768;
    ApplySukutGain(pcm,out,20,gain);
    for(auto f:out)assert(std::isfinite(f) && std::abs(f)<=1);
  }
  std::cout<<"PASS migration, 20 performance combinations, mute persistence, gain protection\n";
  std::filesystem::path dir(argv[1]);
  for(int level:{0,1,4,2,3}) {
    auto buf=AudioBuffering::ForLevel(level==3?1:level);
    RealtimeCleaner engine(dir/"separator.tflite",dir/"window_576_q15.bin",dir/"window_960_q15.bin",true,std::chrono::milliseconds(buf.burst_ms),true);
    auto saving=std::make_shared<std::atomic<int>>(0);
    engine.SetCpuControl(saving);
    if(level==3){int picked=engine.CalibrateWindows(); assert(picked==1 || picked==2 || picked==4);}
    engine.EnableEfficiency(true);
    engine.Configure({0,-100,0,100,0},true);
    assert(engine.Warmup({}));
    AudioLevel::PcmHop hop{},output{};
    std::array<int16_t,StreamingDsp::kFirstInputFrames*2> first{};
    first.fill(600);
    engine.Process(first,true,output);
    int peak=0;
    for(int j=0;j<80;j++){
      saving->store(j/20);
      for(size_t i=0;i<hop.size();i++)hop[i]=int16_t(5000*sin(.051*(i/2+j*hop.size()/2)));
      engine.Process(hop,false,output);
      for(auto i:output)peak=std::max(peak,std::abs(int(i)));
    }
    auto r=engine.Snapshot();
    std::cout<<"profile="<<level<<" calibrated="<<r.smart_profile<<" inferences="<<r.ai_runs<<" reuse="<<r.mask_reuses<<" peak="<<peak<<" fallbacks="<<r.fallbacks<<std::endl;
    assert(peak>0 && r.ai_runs>0);
    if(level!=3)assert(r.mask_reuses>0);
  }
}
