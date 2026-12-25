#pragma once
#include <cstdint>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

namespace sukut::host {
struct SourceAppChoice { std::uint32_t pid; std::wstring name; };
// Only called for an explicit flyout/catalog request, never by idle polling.
std::vector<SourceAppChoice> VisibleSourceApps();
// Every running process with its parent and program name.
struct ProcessLink { std::uint32_t parent; std::wstring executable; };
using ProcessTree = std::unordered_map<std::uint32_t, ProcessLink>;
ProcessTree RunningProcesses();
// One choice for each app, as in the window's SourceAppDiscovery: a program and
// its own child processes are one app. The audio process is kept because
// Windows can refuse to route audio from the main one; a saved choice stays.
std::vector<SourceAppChoice> MergeSourceApps(const std::vector<SourceAppChoice>& sessions,
                                          const std::vector<SourceAppChoice>& windows,
                                          const ProcessTree& processes = {}, std::uint32_t selected = 0);
// Mirrors the main window's endpoint-name mapping, including USB headsets
// that Windows names "Speakers (HyperX...)". Unknown devices use a speaker.
const wchar_t* OutputGlyph(std::wstring_view name);
}  // namespace sukut::host
