#pragma once

// "Filter a file": a list of videos and audio recordings. Each has its own
// settings and can be played before and after filtering. Copies are made one
// after the other in the background, while the page stays usable. Everything stays on this computer, the originals are only read, and live
// filtering keeps its own settings.
#include <algorithm>
#include <atomic>
#include <filesystem>
#include <functional>
#include <map>
#include <memory>
#include <string>
#include <thread>
#include <utility>
#include <vector>

#include <adwaita.h>

#include "media/MediaFile.h"

namespace sukut::window {

class FilePage {
 public:
  struct Levels {
    int mode = 1, background = 0;  // 1 Music Filter, 2 Custom Mix, 3 Strict
    bool advanced = false;
    int stems[3] = {0, -20, 0};    // voice, music, background; -21 mutes
    bool louder = false;           // amplification of the filtered sound
    int boost = 6;                 // its level in dB, kept while it is off
    media::FileMix Mix() const;
  };
  struct Host {
    std::filesystem::path engine;
    std::function<Levels()> levels;           // the live settings, where a new page begins
    std::function<std::string()> live_output; // the speaker behind live filtering, empty while it is off
    bool keep_note = true;                    // false for screenshots: writes nothing
    std::string sink;                         // screenshots: a silent sink
    std::filesystem::path list;               // tests: where the list is written down
  };

  explicit FilePage(Host host);
  ~FilePage();
  FilePage(const FilePage&) = delete;
  FilePage& operator=(const FilePage&) = delete;

  GtkWidget* Build(bool arabic);  // a new page after a change of language
  void Add(const std::vector<std::filesystem::path>& paths);
  void Enter();
  void Leave();                   // another page is shown: stop playing
  bool Saving() const { return working_ || std::any_of(items_.begin(), items_.end(), [](const auto& x) { return x->Busy(); }); }
  void AskToStop(std::function<void()> stopped);
  void UseForTest(bool trim, const std::string& sink) { test_trim_ = trim; host_.sink = sink; }
  bool ReadyForTest() const { return !opening_ && !reading_ && (!file_ || !file_->HasVideo() || !picture_ || gtk_picture_get_paintable(GTK_PICTURE(picture_))); }
  // Shows the file at `at`; true once it is there.
  bool SelectForTest(std::size_t at) { if (at < items_.size() && current_ != items_[at]) Select(items_[at]); return ReadyForTest(); }
  // Filters every file into `folder`; true once `done` copies are ready.
  bool WorkForTest(const std::filesystem::path& folder, std::ptrdiff_t done) {
    if (!ReadyForTest()) return false;
    if (folder_.empty()) { folder_ = folder; if (items_.size() > 1) items_[1]->levels.mode = 3; Line(Open(), {}); }
    return std::count_if(items_.begin(), items_.end(), [](const auto& x) { return x->state == State::Saved; }) >= done;
  }
  // Writes the list down, reads it into another page as after a restart, and compares them.
  bool RememberForTest(const std::filesystem::path& folder);
  void ScrollForTest() {
    GtkAdjustment* at = gtk_scrolled_window_get_vadjustment(GTK_SCROLLED_WINDOW(scroll_));
    gtk_adjustment_set_value(at, gtk_adjustment_get_upper(at));
  }

 private:
  enum class State { Ready, Waiting, Saving, Saved, Failed };
  struct Job { std::atomic<bool> cancel{false}; std::atomic<double> part{0}; };
  struct Item {
    std::filesystem::path path, target, saved;  // `target`: the chosen name of a single copy
    State state = State::Ready;
    std::string problem;      // why it can't be opened or saved
    bool unreadable = false;  // it can't be opened at all
    bool known = false, video = false, keeps_video = false;  // `known`: it was opened once
    std::int64_t duration = 0, start = 0, end = 0;
    Levels levels;            // every file has its own settings
    bool audio_only = false;
    std::shared_ptr<Job> job;
    std::int64_t kept_start = 0, kept_end = 0;  // the trimmed part from the last time, until the file was opened
    GdkTexture* picture = nullptr;
    Item() = default;
    Item(const Item&) = delete;
    Item& operator=(const Item&) = delete;
    ~Item();
    void Learn(const media::MediaFile& file);
    void Reopen();
    std::string Key() const;
    bool Whole() const { return start == 0 && end == duration; }
    bool Busy() const { return state == State::Waiting || state == State::Saving; }
    bool SavesVideo() const { return keeps_video && !audio_only; }
  };
  struct Row { GtkWidget *row = nullptr, *tile = nullptr, *side = nullptr, *percent = nullptr; std::string key; };
  const char* L(const char* en, const char* ar) const { return arabic_ ? ar : en; }
  std::string Explain(const std::string& reason) const;
  void Render();
  void Forget();
  void PaintProblem();
  void Start();
  GtkWidget* ListPart();
  void PaintList();
  void PaintRow(const Item& item);
  void PaintFoot();
  void PaintProgress();
  void ShowPlayer();
  void ShowOptions();
  void Changed();
  void UseForAll();
  const char* ModeName(int mode) const;
  std::string Detail(const Item& item) const;
  static std::string Percent(const Item& item);
  std::vector<std::shared_ptr<Item>> Open() const;
  std::shared_ptr<Item> Next(std::size_t from) const;
  void Select(const std::shared_ptr<Item>& item);
  void Remove(const std::shared_ptr<Item>& item);
  void Cancel(const std::shared_ptr<Item>& item);
  void Empty();
  void ReadNext();
  void Unreadable(const std::string& why);
  void Launch(const std::filesystem::path& path, bool folder);
  GtkWidget* Controls();
  void RenderLevels();
  GtkWidget* Trim();
  GtkWidget* Choice(std::initializer_list<std::pair<const char*, const char*>> names, int selected, const char* label, std::function<void(int)> chosen, bool tall = false);
  GtkWidget* Level(const char* name, double least, double most, double value, std::function<std::string(int)> text, std::function<void(int)> commit);
  std::string Decibels(int db, bool mutes) const;
  void Choose();
  void Begin(std::vector<std::shared_ptr<Item>> items);
  void PickFolder(std::vector<std::shared_ptr<Item>> then);
  void Line(const std::vector<std::shared_ptr<Item>>& items, const std::filesystem::path& target);
  void Work();
  void Release();
  void Follow();
  void PaintTime();
  std::filesystem::path Note() const;
  GtkWidget* Louder();
  // The list is still there the next time, with every setting.
  std::filesystem::path ListFile() const;
  void Recall();
  void Keep();
  void KeepSoon();
  GtkWindow* Window() const;

  Host host_;
  bool test_trim_ = false;
  bool arabic_ = false, opening_ = false, painting_ = false, trim_open_ = false, resume_ = false, reading_ = false, working_ = false;
  std::string problem_;
  std::vector<std::shared_ptr<Item>> items_;
  std::shared_ptr<Item> current_;
  std::shared_ptr<Item> wanted_;  // from the last time, opened with the page
  std::map<const Item*, Row> rows_;
  std::filesystem::path folder_;
  std::shared_ptr<media::MediaFile> file_;
  std::unique_ptr<media::Preview> preview_;
  std::int64_t position_ = 0;
  unsigned turn_ = 0;
  std::shared_ptr<bool> alive_ = std::make_shared<bool>(true);
  std::thread writer_;
  std::function<void()> stopped_;
  guint tick_ = 0, release_ = 0, progress_ = 0, keep_ = 0;

  GtkWidget *page_ = nullptr, *scroll_ = nullptr, *clamp_ = nullptr, *foot_ = nullptr, *notice_ = nullptr;
  GtkWidget *list_ = nullptr, *list_title_ = nullptr, *clear_ = nullptr, *stage_ = nullptr, *options_ = nullptr;
  GtkWidget *body_ = nullptr, *picture_ = nullptr, *play_ = nullptr, *seek_ = nullptr, *time_ = nullptr;
  GtkWidget *bar_ = nullptr, *percent_ = nullptr, *mix_ = nullptr;
};

}  // namespace sukut::window
