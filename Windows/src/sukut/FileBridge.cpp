// The window's file page. It works without the audio host, a cable or a running filter.
#include <windows.h>

#include <mutex>
#include <string>

#include "file/MediaFile.h"

namespace {
thread_local std::string file_error;
struct OpenRecording {
  OpenRecording(const wchar_t* path, const wchar_t* resources) : file(path, std::filesystem::path(resources) / L"assets/engine") {}
  cleanwave::MediaFile file;
  std::mutex preview;  // seeking and reading arrive on different threads
};
template <class Work>
int Guard(Work work) {
  try { return work(); }
  catch (const cleanwave::FileError& problem) { file_error = problem.what(); }
  catch (const std::exception&) { file_error = "unsupported"; }
  return -1;
}
}  // namespace
#define EXPORT extern "C" __declspec(dllexport)

EXPORT int __cdecl Sukut_FileError(char* output, int capacity) {
  const auto needed = static_cast<int>(file_error.size() + 1);
  if (output && capacity >= needed) memcpy(output, file_error.c_str(), static_cast<std::size_t>(needed));
  return needed;
}
EXPORT void* __cdecl Sukut_FileOpen(const wchar_t* path, const wchar_t* resources, long long* duration, int* video) {
  OpenRecording* open = nullptr;
  Guard([&] {
    open = new OpenRecording(path, resources);
    *duration = open->file.Duration();
    *video = open->file.KeepsVideo() ? 2 : open->file.HasVideo() ? 1 : 0;
    return 0;
  });
  return open;
}
EXPORT void __cdecl Sukut_FileClose(void* file) { delete static_cast<OpenRecording*>(file); }
EXPORT long long __cdecl Sukut_FileCut(void* file, long long time) {
  long long cut = time;
  Guard([&] { cut = static_cast<OpenRecording*>(file)->file.VideoCut(time); return 0; });
  return cut;
}
EXPORT int __cdecl Sukut_FileSeek(void* file, long long time, int voice, int music, int background, int boost) {
  return Guard([&] { auto& f = *static_cast<OpenRecording*>(file); const std::lock_guard hold(f.preview); f.file.Seek(time, {voice, music, background, boost}); return 0; });
}
EXPORT int __cdecl Sukut_FileRead(void* file, short* filtered, short* original, int frames) {
  return Guard([&] { auto& f = *static_cast<OpenRecording*>(file); const std::lock_guard hold(f.preview); return f.file.Read(filtered, original, frames); });
}
EXPORT int __cdecl Sukut_FileSave(void* file, const wchar_t* target, long long start, long long end, int video, int voice, int music, int background, int boost,
                                  int(__stdcall* progress)(double)) {
  return Guard([&] {
    static_cast<OpenRecording*>(file)->file.Save(target, start, end, video != 0, {voice, music, background, boost}, [&](double part) { return !progress || progress(part) != 0; });
    return 0;
  });
}
