#include "window/FilePage.h"

#include <algorithm>
#include <cctype>
#include <cmath>
#include <utility>

#include "window/Model.h"
#include "window/Widgets.h"

namespace sukut::window {
namespace {

constexpr std::int64_t kSecond = 1'000'000'000;
constexpr const char* kFilterIcon = "io.github.altarafiya.Sukut-music-filter-symbolic";

// A callback that lives as long as its widget.
void On(GtkWidget* widget, const char* signal, std::function<void()> work) {
  g_signal_connect_data(widget, signal, G_CALLBACK(+[](GtkWidget*, gpointer data) { (*static_cast<std::function<void()>*>(data))(); }),
                        new std::function<void()>(std::move(work)), +[](gpointer data, GClosure*) { delete static_cast<std::function<void()>*>(data); }, G_CONNECT_DEFAULT);
}
// Runs `work` on the main loop, from any thread.
void Later(std::function<void()> work) {
  g_idle_add_full(G_PRIORITY_DEFAULT, +[](gpointer data) -> gboolean { (*static_cast<std::function<void()>*>(data))(); return G_SOURCE_REMOVE; },
                  new std::function<void()>(std::move(work)), +[](gpointer data) { delete static_cast<std::function<void()>*>(data); });
}
GtkWidget* Column(int spacing) { return gtk_box_new(GTK_ORIENTATION_VERTICAL, spacing); }
GtkWidget* Card(std::initializer_list<GtkWidget*> parts) {
  GtkWidget* card = Column(12);
  AddClasses(card, {"card", "tool-card"});
  for (GtkWidget* part : parts) gtk_box_append(GTK_BOX(card), part);
  return card;
}
GtkWidget* Heading(const char* icon, const std::string& text) {
  GtkWidget* row = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 10);
  gtk_box_append(GTK_BOX(row), Icon(icon, "accent-text"));
  gtk_box_append(GTK_BOX(row), Label(text, "heading", false));
  return row;
}
// A symbol on a soft square in the accent colour.
GtkWidget* Badge(const char* name, int size, bool wide = false) {
  GtkWidget* icon = Icon(name, "accent-text");
  gtk_image_set_pixel_size(GTK_IMAGE(icon), size * 2 / 5);
  gtk_widget_add_css_class(icon, "file-badge");
  gtk_widget_set_size_request(icon, wide ? size * 5 / 3 : size, size);
  gtk_widget_set_halign(icon, GTK_ALIGN_CENTER);
  gtk_widget_set_valign(icon, GTK_ALIGN_CENTER);
  return icon;
}
GtkWidget* Centred(GtkWidget* label) {
  gtk_label_set_xalign(GTK_LABEL(label), .5F);
  gtk_label_set_justify(GTK_LABEL(label), GTK_JUSTIFY_CENTER);
  return label;
}
GtkWidget* Pill(const char* icon, const char* text, std::function<void()> work, bool main = false, bool small = false) {
  GtkWidget* button = gtk_button_new();
  GtkWidget* content = adw_button_content_new();
  adw_button_content_set_icon_name(ADW_BUTTON_CONTENT(content), icon);
  adw_button_content_set_label(ADW_BUTTON_CONTENT(content), text);
  gtk_button_set_child(GTK_BUTTON(button), content);
  if (!small) gtk_widget_add_css_class(button, "pill");
  gtk_widget_set_valign(button, GTK_ALIGN_CENTER);
  if (main) gtk_widget_add_css_class(button, "suggested-action");
  gtk_widget_set_halign(button, GTK_ALIGN_CENTER);
  g_object_set_data_full(G_OBJECT(button), "sukut-name", g_strdup(text), g_free);
  On(button, "clicked", std::move(work));
  return button;
}
// The picture stands in an area of one shape for every file, so the page doesn't move from one to the next.
constexpr int kPictureHeight = 420;
GtkWidget* Screen(GtkWidget* picture) {
  GtkWidget* stage = adw_bin_new();
  adw_bin_set_child(ADW_BIN(stage), picture);
  gtk_widget_set_layout_manager(stage, gtk_custom_layout_new(
      +[](GtkWidget*) { return GTK_SIZE_REQUEST_HEIGHT_FOR_WIDTH; },
      +[](GtkWidget* widget, GtkOrientation way, int size, int* least, int* natural, int*, int*) {
        GtkWidget* child = gtk_widget_get_first_child(widget);
        gtk_widget_measure(child, way, size, nullptr, nullptr, nullptr, nullptr);
        constexpr double shape = 16.0 / 9;
        *least = *natural = 0;
        if (way == GTK_ORIENTATION_HORIZONTAL) *natural = static_cast<int>(std::lround(kPictureHeight * shape));
        else *least = *natural = size < 0 ? kPictureHeight : std::clamp(static_cast<int>(std::lround(size / shape)), 1, kPictureHeight);
      },
      +[](GtkWidget* widget, int width, int height, int) { gtk_widget_allocate(gtk_widget_get_first_child(widget), width, height, -1, nullptr); }));
  return stage;
}
// The list, the player and the options. With enough room the options stand beside the other two,
// otherwise everything is one below the other.
struct Places { GtkAllocation part[3]; int height; };
Places Arrange(GtkWidget* widget, int width) {
  constexpr int gap = 14;
  GtkWidget *list = gtk_widget_get_first_child(widget), *player = gtk_widget_get_next_sibling(list), *options = gtk_widget_get_next_sibling(player);
  const auto high = [](GtkWidget* part, int w) { int natural = 0, least = 0; gtk_widget_measure(part, GTK_ORIENTATION_VERTICAL, w, &least, &natural, nullptr, nullptr); return natural; };
  if (width < 720) {
    const int a = high(list, width), b = high(player, width), c = high(options, width);
    return {{{0, 0, width, a}, {0, a + gap, width, b}, {0, a + b + 2 * gap, width, c}}, a + b + c + 2 * gap};
  }
  const int side = std::clamp(width * 3 / 10, 286, 400), main = width - side - gap, a = high(list, main), b = high(player, main), c = high(options, side);
  const bool rtl = gtk_widget_get_direction(widget) == GTK_TEXT_DIR_RTL;
  const int x = rtl ? side + gap : 0;
  return {{{x, b + gap, main, a}, {x, 0, main, b}, {rtl ? 0 : main + gap, 0, side, c}}, std::max(a + b + gap, c)};
}
GtkWidget* Columns(std::initializer_list<GtkWidget*> parts) {
  GtkWidget* box = gtk_box_new(GTK_ORIENTATION_VERTICAL, 0);
  for (GtkWidget* part : parts) gtk_box_append(GTK_BOX(box), part);
  gtk_widget_set_layout_manager(box, gtk_custom_layout_new(
      +[](GtkWidget*) { return GTK_SIZE_REQUEST_HEIGHT_FOR_WIDTH; },
      +[](GtkWidget* widget, GtkOrientation way, int size, int* least, int* natural, int*, int*) {
        int widest = 0;
        for (GtkWidget* part = gtk_widget_get_first_child(widget); part; part = gtk_widget_get_next_sibling(part)) {
          int one = 0;
          gtk_widget_measure(part, GTK_ORIENTATION_HORIZONTAL, -1, &one, nullptr, nullptr, nullptr);
          widest = std::max(widest, one);
        }
        if (way == GTK_ORIENTATION_HORIZONTAL) { *least = widest; *natural = std::max(widest, 1500); }
        else *least = *natural = Arrange(widget, std::max(size, widest)).height;
      },
      +[](GtkWidget* widget, int width, int, int) {
        const Places places = Arrange(widget, width);
        int i = 0;
        for (GtkWidget* part = gtk_widget_get_first_child(widget); part; part = gtk_widget_get_next_sibling(part), ++i) gtk_widget_size_allocate(part, &places.part[i], -1);
      }));
  return box;
}
void SetName(GtkWidget* widget, const char* name) {
  gtk_accessible_update_property(GTK_ACCESSIBLE(widget), GTK_ACCESSIBLE_PROPERTY_LABEL, name, -1);
  g_object_set_data_full(G_OBJECT(widget), "sukut-name", g_strdup(name), g_free);
}

}  // namespace

media::FileMix FilePage::Levels::Mix() const {
  const int more = louder ? std::clamp(boost, 0, 20) : 0;
  if (mode == 3) return {0, -100, -100, more};
  if (mode == 2 && advanced) {
    const auto gain = [](int db) { return db <= -21 ? -100 : std::min(db, 10); };
    return {gain(stems[0]), gain(stems[1]), gain(stems[2]), more};
  }
  return {0, -100, mode == 2 ? std::clamp(background, -20, 10) : 0, more};
}

namespace {
bool LooksLikeVideo(const std::filesystem::path& path) {
  std::string end = path.extension().string();
  std::transform(end.begin(), end.end(), end.begin(), [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
  for (const char* sound : {".mp3", ".m4a", ".wav", ".flac", ".ogg", ".oga", ".opus", ".aac", ".wma"}) if (end == sound) return false;
  return true;
}
}  // namespace

FilePage::Item::~Item() { if (picture) g_object_unref(picture); }
std::string FilePage::Item::Key() const { return std::to_string(static_cast<int>(state)) + (known ? "k" : "") + (unreadable ? "u" : "") + (picture ? "p" : "") + (video ? "v" : ""); }
// A finished copy no longer matches after a change, so the file can be filtered again. The copy itself stays.
void FilePage::Item::Reopen() { if (!Busy() && !unreadable) { state = State::Ready; problem.clear(); } }
void FilePage::Item::Learn(const media::MediaFile& file) {
  if (known) return;
  known = true;
  duration = end = file.Duration();
  video = file.HasVideo();
  keeps_video = file.KeepsVideo();
  if (kept_end > kept_start && kept_end <= duration) { start = kept_start; end = kept_end; }
  kept_start = kept_end = 0;
}

FilePage::FilePage(Host host) : host_(std::move(host)) {
  if (!host_.keep_note) return;
  Recall();
  // A copy that was cut short (Sukut or the computer stopped) is removed now.
  gchar* text = nullptr;
  if (!g_file_get_contents(Note().c_str(), &text, nullptr, nullptr)) return;
  const std::string left = text;
  g_free(text);
  std::error_code code;
  if (g_str_has_suffix(left.c_str(), ".sukut-part")) std::filesystem::remove(left, code);
  std::filesystem::remove(Note(), code);
}

FilePage::~FilePage() {
  Keep();
  *alive_ = false;
  for (const auto& item : items_) if (item->job) item->job->cancel = true;
  if (writer_.joinable()) writer_.join();
  if (tick_) g_source_remove(tick_);
  if (release_) g_source_remove(release_);
  if (progress_) g_source_remove(progress_);
  preview_.reset();
}

// Only paths and settings are written down, never anything from the files.
std::filesystem::path FilePage::ListFile() const { return !host_.list.empty() ? host_.list : std::filesystem::path(g_get_user_state_dir()) / "sukut" / "files.ini"; }
void FilePage::KeepSoon() {
  if (!host_.keep_note) return;
  if (keep_) g_source_remove(keep_);
  keep_ = g_timeout_add(700, +[](gpointer self) -> gboolean { static_cast<FilePage*>(self)->keep_ = 0; static_cast<FilePage*>(self)->Keep(); return G_SOURCE_REMOVE; }, this);
}
void FilePage::Keep() {
  if (keep_) g_source_remove(keep_);
  keep_ = 0;
  if (!host_.keep_note) return;
  std::error_code code;
  if (items_.empty() && folder_.empty()) { std::filesystem::remove(ListFile(), code); return; }
  GKeyFile* list = g_key_file_new();
  if (!folder_.empty()) g_key_file_set_string(list, "list", "folder", folder_.c_str());
  int number = 0;
  for (const auto& item : items_) {
    if (item->unreadable) continue;
    const std::string group = "file " + std::to_string(number++);
    const char* g = group.c_str();
    Levels& levels = item->levels;
    g_key_file_set_string(list, g, "path", item->path.c_str());
    g_key_file_set_integer(list, g, "mode", levels.mode);
    g_key_file_set_integer(list, g, "background", levels.background);
    g_key_file_set_boolean(list, g, "advanced", levels.advanced);
    g_key_file_set_integer_list(list, g, "stems", levels.stems, 3);
    g_key_file_set_boolean(list, g, "louder", levels.louder);
    g_key_file_set_integer(list, g, "boost", levels.boost);
    g_key_file_set_boolean(list, g, "audio", item->audio_only);
    g_key_file_set_int64(list, g, "start", item->known ? item->start : item->kept_start);
    g_key_file_set_int64(list, g, "end", item->known ? item->end : item->kept_end);
    if (item->state == State::Saved) g_key_file_set_string(list, g, "saved", item->saved.c_str());
    if (item == current_) g_key_file_set_boolean(list, g, "open", TRUE);
  }
  g_mkdir_with_parents(ListFile().parent_path().c_str(), 0700);
  g_key_file_save_to_file(list, ListFile().c_str(), nullptr);
  g_key_file_free(list);
}
void FilePage::Recall() {
  GKeyFile* list = g_key_file_new();
  if (g_key_file_load_from_file(list, ListFile().c_str(), G_KEY_FILE_NONE, nullptr)) {
    std::error_code code;
    const auto text = [&](const char* group, const char* key) {
      gchar* value = g_key_file_get_string(list, group, key, nullptr);
      const std::string out = value ? value : "";
      g_free(value);
      return out;
    };
    if (const std::string folder = text("list", "folder"); !folder.empty() && std::filesystem::is_directory(folder, code)) folder_ = folder;
    for (int number = 0;; ++number) {
      const std::string group = "file " + std::to_string(number);
      const char* g = group.c_str();
      if (!g_key_file_has_group(list, g)) break;
      // Files that were moved or deleted meanwhile are left out.
      const std::filesystem::path path = text(g, "path");
      if (path.empty() || !std::filesystem::is_regular_file(path, code)) continue;
      auto item = std::make_shared<Item>();
      item->path = path;
      Levels& levels = item->levels;
      levels.mode = std::clamp(g_key_file_get_integer(list, g, "mode", nullptr), 1, 3);
      levels.background = std::clamp(g_key_file_get_integer(list, g, "background", nullptr), -20, 10);
      levels.advanced = g_key_file_get_boolean(list, g, "advanced", nullptr);
      gsize count = 0;
      if (gint* stems = g_key_file_get_integer_list(list, g, "stems", &count, nullptr)) {
        if (count == 3) for (int i = 0; i < 3; ++i) levels.stems[i] = std::clamp(stems[i], -21, 10);
        g_free(stems);
      }
      levels.louder = g_key_file_get_boolean(list, g, "louder", nullptr);
      levels.boost = std::clamp(g_key_file_get_integer(list, g, "boost", nullptr), 1, 20);
      item->audio_only = g_key_file_get_boolean(list, g, "audio", nullptr);
      item->kept_start = std::max<std::int64_t>(0, g_key_file_get_int64(list, g, "start", nullptr));
      item->kept_end = g_key_file_get_int64(list, g, "end", nullptr);
      if (const std::string saved = text(g, "saved"); !saved.empty() && std::filesystem::is_regular_file(saved, code)) { item->state = State::Saved; item->saved = saved; }
      if (g_key_file_get_boolean(list, g, "open", nullptr)) wanted_ = item;
      items_.push_back(std::move(item));
    }
    if (!wanted_ && !items_.empty()) wanted_ = items_.front();
  }
  g_key_file_free(list);
}
bool FilePage::RememberForTest(const std::filesystem::path& folder) {
  if (!ReadyForTest() || items_.size() < 2) return false;
  Host host = host_;
  host.list = folder / "remembered.ini";
  host.keep_note = true;
  auto& item = *items_[1];
  const Levels before = item.levels;
  item.levels = {3, -7, true, {1, -21, 4}, true, 14};
  item.start = 1 * 1000000000LL;
  item.end = 3 * 1000000000LL;
  std::swap(host_, host);
  Keep();
  std::swap(host_, host);
  bool same = false;
  {
    FilePage again(host);
    const auto readable = std::count_if(items_.begin(), items_.end(), [](const auto& x) { return !x->unreadable; });
    if (static_cast<std::ptrdiff_t>(again.items_.size()) == readable && again.wanted_ && again.wanted_->path == current_->path) {
      const auto& twin = *again.items_[1];
      const Levels &a = item.levels, &b = twin.levels;
      same = twin.path == item.path && a.mode == b.mode && a.background == b.background && a.advanced == b.advanced && std::equal(a.stems, a.stems + 3, b.stems) &&
             a.louder == b.louder && a.boost == b.boost && twin.kept_start == item.start && twin.kept_end == item.end && again.items_[0]->levels.mode == items_[0]->levels.mode;
    }
  }
  item.levels = before;
  item.start = 0;
  item.end = item.duration;
  return same;
}
// The files from the last time are opened when the page is, not already when Sukut starts.
void FilePage::Enter() {
  media::WarmUp();
  if (!current_ && wanted_) { const auto item = std::exchange(wanted_, nullptr); if (std::find(items_.begin(), items_.end(), item) != items_.end()) Select(item); ReadNext(); }
}

std::filesystem::path FilePage::Note() const { return std::filesystem::path(g_get_user_cache_dir()) / "sukut" / "file-unfinished"; }
GtkWindow* FilePage::Window() const { return page_ ? GTK_WINDOW(gtk_widget_get_root(page_)) : nullptr; }

GtkWidget* FilePage::Build(bool arabic) {
  arabic_ = arabic;
  page_ = adw_toolbar_view_new();
  gtk_widget_add_css_class(page_, "file-page");
  scroll_ = gtk_scrolled_window_new();
  gtk_scrolled_window_set_policy(GTK_SCROLLED_WINDOW(scroll_), GTK_POLICY_NEVER, GTK_POLICY_AUTOMATIC);
  adw_toolbar_view_set_content(ADW_TOOLBAR_VIEW(page_), scroll_);
  foot_ = adw_bin_new();
  adw_toolbar_view_add_bottom_bar(ADW_TOOLBAR_VIEW(page_), foot_);
  adw_toolbar_view_set_bottom_bar_style(ADW_TOOLBAR_VIEW(page_), ADW_TOOLBAR_RAISED_BORDER);
  GtkWidget* clamp = clamp_ = adw_clamp_new();
  body_ = Column(14);
  for (auto edge : {gtk_widget_set_margin_top, gtk_widget_set_margin_bottom, gtk_widget_set_margin_start, gtk_widget_set_margin_end}) edge(body_, 18);
  adw_clamp_set_child(ADW_CLAMP(clamp), body_);
  gtk_scrolled_window_set_child(GTK_SCROLLED_WINDOW(scroll_), clamp);
  g_signal_connect(page_, "destroy", G_CALLBACK(+[](GtkWidget* page, gpointer pointer) {
    auto* self = static_cast<FilePage*>(pointer);
    if (self->page_ != page) return;  // already replaced by a new language
    self->page_ = self->body_ = nullptr;
    self->Forget();
  }), this);
  GtkDropTarget* drop = gtk_drop_target_new(GDK_TYPE_FILE_LIST, GDK_ACTION_COPY);
  g_signal_connect(drop, "drop", G_CALLBACK(+[](GtkDropTarget*, const GValue* value, double, double, gpointer pointer) -> gboolean {
    auto* self = static_cast<FilePage*>(pointer);
    GSList* files = gdk_file_list_get_files(static_cast<GdkFileList*>(g_value_get_boxed(value)));
    std::vector<std::filesystem::path> paths;
    for (GSList* at = files; at; at = at->next)
      if (gchar* path = g_file_get_path(G_FILE(at->data))) { if (g_file_test(path, G_FILE_TEST_IS_REGULAR)) paths.emplace_back(path); g_free(path); }
    g_slist_free(files);
    const bool taken = !paths.empty();
    if (taken) self->Add(paths);
    return taken;
  }), this);
  gtk_widget_add_controller(page_, GTK_EVENT_CONTROLLER(drop));
  Render();
  return page_;
}

std::string FilePage::Explain(const std::string& reason) const {
  if (reason == "no_sound") return L("This video has no sound to filter.", "لا يوجد في هذا المقطع صوت لترشيحه.");
  if (reason == "protected") return L("This file is protected, so it can’t be filtered.", "هذا الملف محمي، فلا يمكن ترشيحه.");
  if (reason == "no_space") return L("There isn’t enough free space. Free some space and try again.", "المساحة الفارغة لا تكفي. وفّر مساحة ثم حاول مرة أخرى.");
  if (reason == "save_failed") return L("The copy couldn’t be saved there. Try another folder.", "تعذّر حفظ النسخة هناك. جرّب مجلدًا آخر.");
  if (reason == "same_file") return L("Choose another name. Sukut doesn’t replace your original.", "اختر اسمًا آخر. لا يستبدل سُكوت ملفك الأصلي.");
  if (reason == "unavailable") return L("This file can’t be opened. Choose it again.", "تعذّر فتح هذا الملف. اختره مرة أخرى.");
  return L("This computer can’t play this type of file.", "لا يستطيع هذا الحاسوب تشغيل هذا النوع من الملفات.");
}

// The parts of a page that is gone.
void FilePage::Forget() {
  scroll_ = page_ ? scroll_ : nullptr;
  foot_ = page_ ? foot_ : nullptr;
  notice_ = list_ = list_title_ = clear_ = stage_ = options_ = nullptr;
  picture_ = play_ = seek_ = time_ = bar_ = percent_ = mix_ = nullptr;
  rows_.clear();
}

// Builds the page for the first file, after the last one is gone and for a new language. Everything
// else changes only its own part, so nothing moves.
void FilePage::Render() {
  if (!body_) return;
  Forget();
  while (GtkWidget* child = gtk_widget_get_first_child(body_)) gtk_box_remove(GTK_BOX(body_), child);
  gtk_widget_set_valign(body_, items_.empty() ? GTK_ALIGN_CENTER : GTK_ALIGN_START);
  // Two columns use a large window; the start page stays easy to read.
  const int room = items_.empty() ? 820 : 1500;
  adw_clamp_set_maximum_size(ADW_CLAMP(clamp_), room);
  adw_clamp_set_tightening_threshold(ADW_CLAMP(clamp_), room);
  notice_ = adw_bin_new();
  gtk_box_append(GTK_BOX(body_), notice_);
  PaintProblem();
  if (items_.empty()) Start();
  else {
    GtkWidget* list = ListPart();
    stage_ = adw_bin_new();
    options_ = adw_bin_new();
    for (GtkWidget* part : {stage_, options_}) {
      AddClasses(part, {"card", "tool-card"});
      gtk_widget_set_valign(part, GTK_ALIGN_START);
    }
    gtk_box_append(GTK_BOX(body_), Columns({list, stage_, options_}));
    ShowPlayer();
    ShowOptions();
  }
  PaintFoot();
}

void FilePage::PaintProblem() {
  if (!notice_) return;
  gtk_widget_set_visible(notice_, !problem_.empty());
  if (problem_.empty()) { adw_bin_set_child(ADW_BIN(notice_), nullptr); return; }
  GtkWidget* row = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 10);
  AddClasses(row, {"card", "help-card"});
  gtk_box_append(GTK_BOX(row), Icon("dialog-warning-symbolic", "warning"));
  GtkWidget* text = Label(Explain(problem_));
  gtk_widget_set_hexpand(text, TRUE);
  gtk_box_append(GTK_BOX(row), text);
  adw_bin_set_child(ADW_BIN(notice_), row);
  gtk_accessible_announce(GTK_ACCESSIBLE(notice_), Explain(problem_).c_str(), GTK_ACCESSIBLE_ANNOUNCEMENT_PRIORITY_MEDIUM);
}

void FilePage::Start() {
  GtkWidget* signs = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 12);
  gtk_widget_set_halign(signs, GTK_ALIGN_CENTER);
  for (const char* sign : {"video-x-generic-symbolic", "audio-x-generic-symbolic"}) gtk_box_append(GTK_BOX(signs), Badge(sign, 58));
  GtkWidget* zone = Column(16);
  gtk_widget_add_css_class(zone, "file-drop");
  for (GtkWidget* part : {signs, Centred(Label(L("Drop videos or recordings here", "أفلت المقاطع أو التسجيلات هنا"), "title-2")),
                          Pill("list-add-symbolic", L("Choose files", "اختيار ملفات"), [this] { Choose(); }, true),
                          Centred(Label(L("MP4, MOV, MKV, MP3, M4A, WAV and more", "\u200fMP4 وMOV وMKV وMP3 وM4A وWAV وغيرها"), "dim-label"))}) gtk_box_append(GTK_BOX(zone), part);
  gtk_box_append(GTK_BOX(body_), zone);

  GtkWidget* facts = gtk_flow_box_new();
  gtk_flow_box_set_selection_mode(GTK_FLOW_BOX(facts), GTK_SELECTION_NONE);
  gtk_flow_box_set_homogeneous(GTK_FLOW_BOX(facts), TRUE);
  gtk_flow_box_set_max_children_per_line(GTK_FLOW_BOX(facts), 3);
  gtk_flow_box_set_column_spacing(GTK_FLOW_BOX(facts), 12);
  gtk_flow_box_set_row_spacing(GTK_FLOW_BOX(facts), 12);
  const char* three[][3] = {
      {"view-list-symbolic", L("One file or many", "ملف واحد أو عدة ملفات"), L("Add them to a list and filter them in one go.", "أضفها إلى قائمة ورشّحها دفعة واحدة.")},
      {"audio-headphones-symbolic", L("Listen first", "استمع أولًا"), L("Compare the original with the filtered sound.", "قارن الصوت الأصلي بالصوت بعد الترشيح.")},
      {"security-high-symbolic", L("Your originals are safe", "ملفاتك الأصلية محفوظة"), L("Sukut works on this computer and saves separate copies.", "يعمل سُكوت على هذا الحاسوب ويحفظ نسخًا منفصلة.")}};
  for (const auto& [sign, title, detail] : three) {
    GtkWidget* icon = Icon(sign, "accent-text");
    gtk_image_set_pixel_size(GTK_IMAGE(icon), 20);
    gtk_widget_set_halign(icon, GTK_ALIGN_START);
    GtkWidget* card = Column(6);
    AddClasses(card, {"card", "tool-card"});
    GtkWidget* text = Label(detail, "dim-label");
    gtk_label_set_width_chars(GTK_LABEL(text), 15);
    gtk_label_set_max_width_chars(GTK_LABEL(text), 18);
    for (GtkWidget* part : {icon, Label(title, "heading"), text}) gtk_box_append(GTK_BOX(card), part);
    GtkWidget* cell = gtk_flow_box_child_new();
    gtk_widget_set_focusable(cell, FALSE);
    gtk_flow_box_child_set_child(GTK_FLOW_BOX_CHILD(cell), card);
    gtk_flow_box_append(GTK_FLOW_BOX(facts), cell);
  }
  gtk_box_append(GTK_BOX(body_), facts);
}

// ----- the list -------------------------------------------------------------

GtkWidget* FilePage::ListPart() {
  GtkWidget* head = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 8);
  GtkWidget* title = Heading("view-list-symbolic", "");
  list_title_ = gtk_widget_get_last_child(title);
  gtk_widget_set_hexpand(title, TRUE);
  gtk_box_append(GTK_BOX(head), title);
  gtk_box_append(GTK_BOX(head), Pill("list-add-symbolic", L("Add files", "إضافة ملفات"), [this] { Choose(); }, false, true));
  clear_ = IconButton("user-trash-symbolic", L("Clear the list", "مسح القائمة"));
  On(clear_, "clicked", [this] { Later([this, alive = alive_] { if (*alive) Empty(); }); });
  gtk_box_append(GTK_BOX(head), clear_);

  list_ = gtk_list_box_new();
  gtk_list_box_set_selection_mode(GTK_LIST_BOX(list_), GTK_SELECTION_NONE);
  gtk_widget_add_css_class(list_, "file-list");
  SetName(list_, L("Your files", "ملفاتك"));
  g_signal_connect(list_, "row-activated", G_CALLBACK(+[](GtkListBox*, GtkListBoxRow* row, gpointer pointer) {
    auto* self = static_cast<FilePage*>(pointer);
    const auto at = static_cast<std::size_t>(gtk_list_box_row_get_index(row));
    if (at < self->items_.size()) Later([self, alive = self->alive_, item = self->items_[at]] { if (*alive) self->Select(item); });
  }), this);
  GtkWidget* scroll = gtk_scrolled_window_new();
  gtk_scrolled_window_set_policy(GTK_SCROLLED_WINDOW(scroll), GTK_POLICY_NEVER, GTK_POLICY_AUTOMATIC);
  gtk_scrolled_window_set_propagate_natural_height(GTK_SCROLLED_WINDOW(scroll), TRUE);
  gtk_scrolled_window_set_max_content_height(GTK_SCROLLED_WINDOW(scroll), 372);
  gtk_scrolled_window_set_overlay_scrolling(GTK_SCROLLED_WINDOW(scroll), FALSE);  // beside the buttons, not over them
  gtk_scrolled_window_set_child(GTK_SCROLLED_WINDOW(scroll), list_);
  PaintList();
  return Card({head, scroll});
}

const char* FilePage::ModeName(int mode) const { return mode == 2 ? L("Custom Mix", "مزج مخصّص") : mode == 3 ? L("Strict", "صارم") : L("Music Filter", "مرشّح الموسيقى"); }

std::string FilePage::Detail(const Item& item) const {
  if (item.state == State::Failed) return Explain(item.problem);
  if (item.state == State::Waiting) return L("Waiting", "في الانتظار");
  if (item.state == State::Saving) return L("Filtering…", "جارٍ الترشيح…");
  if (item.state == State::Saved) return L("Your copy is ready", "نسختك جاهزة");
  if (!item.known) return L("Reading…", "جارٍ القراءة…");
  const std::string time = item.Whole() ? media::TimeText(item.duration) : media::TimeText(item.start) + " – " + media::TimeText(item.end);
  return "\u2066" + time + "\u2069  ·  " + ModeName(item.levels.mode) + (item.video && !item.SavesVideo() ? std::string("  ·  ") + L("Audio only", "الصوت فقط") : "");
}

// Brings the rows in line with the list. Rows that stay are only updated, so nothing flickers.
void FilePage::PaintList() {
  KeepSoon();
  if (!list_) return;
  for (auto it = rows_.begin(); it != rows_.end();) {
    if (std::find_if(items_.begin(), items_.end(), [&](const auto& x) { return x.get() == it->first; }) != items_.end()) { ++it; continue; }
    gtk_list_box_remove(GTK_LIST_BOX(list_), it->second.row);
    it = rows_.erase(it);
  }
  for (const auto& item : items_) {
    if (!rows_.count(item.get())) {
      Row& made = rows_[item.get()];
      made.row = adw_action_row_new();
      adw_preferences_row_set_use_markup(ADW_PREFERENCES_ROW(made.row), FALSE);
      adw_preferences_row_set_title(ADW_PREFERENCES_ROW(made.row), item->path.filename().c_str());
      adw_action_row_set_title_lines(ADW_ACTION_ROW(made.row), 1);
      SetName(made.row, item->path.filename().c_str());
      made.tile = adw_bin_new();
      gtk_widget_set_valign(made.tile, GTK_ALIGN_CENTER);
      adw_action_row_add_prefix(ADW_ACTION_ROW(made.row), made.tile);
      made.side = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 4);
      adw_action_row_add_suffix(ADW_ACTION_ROW(made.row), made.side);
      gtk_list_box_append(GTK_LIST_BOX(list_), made.row);
    }
    PaintRow(*item);
  }
  const std::string count = " (" + std::to_string(items_.size()) + ")";
  if (list_title_) gtk_label_set_text(GTK_LABEL(list_title_), (items_.size() == 1 ? std::string(L("Your file", "ملفك")) : L("Your files", "ملفاتك") + count).c_str());
  if (clear_) gtk_widget_set_visible(clear_, items_.size() > 1);
}

void FilePage::PaintRow(const Item& item) {
  KeepSoon();
  const auto found = rows_.find(&item);
  if (found == rows_.end()) return;
  Row& row = found->second;
  adw_action_row_set_subtitle(ADW_ACTION_ROW(row.row), Detail(item).c_str());
  gtk_list_box_row_set_activatable(GTK_LIST_BOX_ROW(row.row), !item.unreadable);
  SetClass(row.row, "file-chosen", current_.get() == &item);
  SetClass(row.row, "file-failed", item.state == State::Failed);
  SetClass(row.row, "file-ready", item.state == State::Saved);
  if (const std::string key = item.Key(); key != row.key) {
    row.key = key;
    row.percent = nullptr;
    const auto self = std::find_if(items_.begin(), items_.end(), [&](const auto& x) { return x.get() == &item; });
    if (self == items_.end()) return;
    const auto keep = *self;
    if (item.picture) {
      GtkWidget* small = gtk_picture_new_for_paintable(GDK_PAINTABLE(item.picture));
      gtk_picture_set_content_fit(GTK_PICTURE(small), GTK_CONTENT_FIT_COVER);
      gtk_widget_set_size_request(small, 60, 36);
      gtk_widget_set_overflow(small, GTK_OVERFLOW_HIDDEN);
      gtk_widget_add_css_class(small, "file-thumb");
      GtkWidget* holder = adw_clamp_new();
      adw_clamp_set_maximum_size(ADW_CLAMP(holder), 60);
      adw_clamp_set_child(ADW_CLAMP(holder), small);
      gtk_widget_set_size_request(holder, 60, 36);
      adw_bin_set_child(ADW_BIN(row.tile), holder);
    } else adw_bin_set_child(ADW_BIN(row.tile), Badge((item.known ? item.video : LooksLikeVideo(item.path)) ? "video-x-generic-symbolic" : "audio-x-generic-symbolic", 36, true));
    while (GtkWidget* child = gtk_widget_get_first_child(row.side)) gtk_box_remove(GTK_BOX(row.side), child);
    GtkWidget* mark = item.state == State::Failed ? Icon("dialog-warning-symbolic", "warning-text") : item.state == State::Saved ? Icon("object-select-symbolic", "ready-text")
        : item.state == State::Saving ? row.percent = Label("", "numeric", false) : item.state == State::Ready && !item.known ? adw_spinner_new() : nullptr;
    if (mark) { gtk_widget_set_margin_end(mark, 4); gtk_box_append(GTK_BOX(row.side), mark); }
    const auto button = [&](const char* icon, const char* name, std::function<void()> work) {
      GtkWidget* made = IconButton(icon, name);
      gtk_widget_add_css_class(made, "flat");
      gtk_widget_set_valign(made, GTK_ALIGN_CENTER);
      // Later: the button itself may be replaced by its own work.
      On(made, "clicked", [this, work = std::move(work)] { Later([alive = alive_, work] { if (*alive) work(); }); });
      gtk_box_append(GTK_BOX(row.side), made);
    };
    if (item.Busy()) button("window-close-symbolic", L("Cancel", "إلغاء"), [this, keep] { Cancel(keep); });
    else {
      if (item.state == State::Saved) {
        button("media-playback-start-symbolic", L("Play the copy", "تشغيل النسخة"), [this, keep] { Launch(keep->saved, false); });
        button("folder-open-symbolic", L("Show in folder", "إظهار في المجلد"), [this, keep] { Launch(keep->saved, true); });
      }
      button("window-close-symbolic", L("Remove from the list", "إزالة من القائمة"), [this, keep] { Remove(keep); });
    }
  }
  if (row.percent) gtk_label_set_text(GTK_LABEL(row.percent), Percent(item).c_str());
}

std::string FilePage::Percent(const Item& item) { return std::to_string(item.job ? static_cast<int>(item.job->part * 100) : 0) + "%"; }

// What can be done with the open file and with the whole list. It stays in sight below the page.
void FilePage::PaintFoot() {
  if (!page_ || !foot_) return;
  bar_ = percent_ = nullptr;
  const auto open = Open();
  adw_toolbar_view_set_reveal_bottom_bars(ADW_TOOLBAR_VIEW(page_), current_ != nullptr);
  if (!current_) { adw_bin_set_child(ADW_BIN(foot_), nullptr); return; }
  const auto item = current_;
  GtkWidget* row = adw_wrap_box_new();
  adw_wrap_box_set_child_spacing(ADW_WRAP_BOX(row), 10);
  adw_wrap_box_set_line_spacing(ADW_WRAP_BOX(row), 8);
  adw_wrap_box_set_align(ADW_WRAP_BOX(row), 1.F);
  adw_wrap_box_set_justify(ADW_WRAP_BOX(row), ADW_JUSTIFY_NONE);
  for (auto edge : {gtk_widget_set_margin_top, gtk_widget_set_margin_bottom}) edge(row, 10);
  for (auto edge : {gtk_widget_set_margin_start, gtk_widget_set_margin_end}) edge(row, 18);
  const auto add = [&](GtkWidget* part) { gtk_widget_set_valign(part, GTK_ALIGN_CENTER); adw_wrap_box_append(ADW_WRAP_BOX(row), part); };
  if (items_.size() > 1 && !folder_.empty()) {
    GtkWidget* place = gtk_button_new();
    GtkWidget* content = adw_button_content_new();
    adw_button_content_set_icon_name(ADW_BUTTON_CONTENT(content), "folder-symbolic");
    adw_button_content_set_label(ADW_BUTTON_CONTENT(content), folder_.filename().empty() ? folder_.c_str() : folder_.filename().c_str());
    adw_button_content_set_can_shrink(ADW_BUTTON_CONTENT(content), TRUE);
    gtk_button_set_child(GTK_BUTTON(place), content);
    gtk_widget_add_css_class(place, "flat");
    Name(place, L("Change the folder for the copies", "تغيير مجلد النسخ"));
    On(place, "clicked", [this] { PickFolder({}); });
    add(place);
  }
  if (item->Busy()) {
    GtkWidget* state = Column(4);
    gtk_widget_set_size_request(state, 190, -1);
    GtkWidget* head = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 8);
    GtkWidget* text = Label(Detail(*item), "heading", false);
    gtk_widget_set_hexpand(text, TRUE);
    percent_ = Label("", "numeric", false);
    gtk_box_append(GTK_BOX(head), text);
    gtk_box_append(GTK_BOX(head), percent_);
    bar_ = gtk_progress_bar_new();
    SetName(bar_, L("Filtering…", "جارٍ الترشيح…"));
    gtk_box_append(GTK_BOX(state), head);
    gtk_box_append(GTK_BOX(state), bar_);
    add(state);
    GtkWidget* stop = IconButton("window-close-symbolic", L("Cancel", "إلغاء"));
    On(stop, "clicked", [this, item] { Later([this, alive = alive_, item] { if (*alive) Cancel(item); }); });
    add(stop);
  } else if (item->state == State::Saved) {
    GtkWidget* text = Heading("object-select-symbolic", L("Your copy is ready", "نسختك جاهزة"));
    add(text);
    add(Pill("media-playback-start-symbolic", L("Play", "تشغيل"), [this, item] { Launch(item->saved, false); }));
    add(Pill("folder-open-symbolic", L("Folder", "المجلد"), [this, item] { Launch(item->saved, true); }));
  }
  if (std::count_if(open.begin(), open.end(), [&](const auto& x) { return x != item; }) > 0)
    add(Pill("edit-copy-symbolic", ((arabic_ ? "ترشيح الكل (" : "Filter all (") + std::to_string(open.size()) + ")").c_str(), [this] { Later([this, alive = alive_] { if (*alive) Begin(Open()); }); }));
  if (!item->Busy() && item->state != State::Saved) {
    GtkWidget* start = Pill(kFilterIcon, items_.size() == 1 ? L("Filter and save", "ترشيح وحفظ") : L("Filter this file", "ترشيح هذا الملف"), [this, item] { Later([this, alive = alive_, item] { if (*alive) Begin({item}); }); }, true);
    gtk_widget_set_sensitive(start, item->known);
    add(start);
  }
  GtkWidget* clamp = adw_clamp_new();
  adw_clamp_set_maximum_size(ADW_CLAMP(clamp), 1500);
  adw_clamp_set_tightening_threshold(ADW_CLAMP(clamp), 1500);
  adw_clamp_set_child(ADW_CLAMP(clamp), row);
  adw_bin_set_child(ADW_BIN(foot_), clamp);
  PaintProgress();
}

void FilePage::PaintProgress() {
  for (const auto& item : items_) if (item->state == State::Saving) PaintRow(*item);
  if (!current_ || !bar_) return;
  gtk_progress_bar_set_fraction(GTK_PROGRESS_BAR(bar_), current_->job ? current_->job->part.load() : 0);
  if (percent_) gtk_label_set_text(GTK_LABEL(percent_), current_->state == State::Saving ? Percent(*current_).c_str() : "");
}

// The files a copy can be made of now.
std::vector<std::shared_ptr<FilePage::Item>> FilePage::Open() const {
  std::vector<std::shared_ptr<Item>> out;
  for (const auto& item : items_) if (!item->unreadable && !item->Busy() && item->state != State::Saved) out.push_back(item);
  return out;
}

void FilePage::Add(const std::vector<std::filesystem::path>& paths) {
  std::shared_ptr<Item> first;
  for (const auto& path : paths) {
    if (path.empty() || std::any_of(items_.begin(), items_.end(), [&](const auto& x) { return x->path == path; })) continue;
    auto item = std::make_shared<Item>();
    item->path = path;
    if (host_.levels) item->levels = host_.levels();
    // The file manager may already have made a small picture of it.
    GFile* file = g_file_new_for_path(path.c_str());
    if (GFileInfo* info = g_file_query_info(file, G_FILE_ATTRIBUTE_THUMBNAIL_PATH, G_FILE_QUERY_INFO_NONE, nullptr, nullptr)) {
      if (const char* small = g_file_info_get_attribute_byte_string(info, G_FILE_ATTRIBUTE_THUMBNAIL_PATH)) item->picture = gdk_texture_new_from_filename(small, nullptr);
      g_object_unref(info);
    }
    g_object_unref(file);
    items_.push_back(item);
    if (!first) first = item;
  }
  if (!first) return;
  problem_.clear();
  if (!current_) Select(first);
  else { PaintList(); ShowOptions(); PaintFoot(); }
  ReadNext();
}

void FilePage::Empty() {
  KeepSoon();
  for (const auto& item : items_) if (item->job) item->job->cancel = true;
  Release();
  items_.clear();
  current_.reset();
  opening_ = trim_open_ = false;
  problem_.clear();
  Render();
}

std::shared_ptr<FilePage::Item> FilePage::Next(std::size_t from) const {
  for (std::size_t i = 0; i < items_.size(); ++i)
    if (const auto& item = items_[(from + i) % items_.size()]; !item->unreadable) return item;
  return nullptr;
}

void FilePage::Remove(const std::shared_ptr<Item>& item) {
  const auto at = std::find(items_.begin(), items_.end(), item);
  if (at == items_.end()) return;
  if (item->job) item->job->cancel = true;
  const auto place = static_cast<std::size_t>(at - items_.begin());
  items_.erase(at);
  if (items_.empty()) { Empty(); return; }
  if (item != current_) { PaintList(); ShowOptions(); PaintFoot(); return; }
  if (auto next = Next(place)) { current_.reset(); Select(next); }
  else { Release(); current_.reset(); opening_ = false; Render(); }
}

// Finds the length of the other files, one at a time, so the list can show it.
void FilePage::ReadNext() {
  if (reading_) return;
  const auto next = std::find_if(items_.begin(), items_.end(), [&](const auto& x) { return !x->known && !x->unreadable && !x->Busy() && x != current_; });
  if (next == items_.end()) return;
  reading_ = true;
  std::thread([this, item = *next, alive = alive_, engine = host_.engine] {
    std::shared_ptr<media::MediaFile> file;
    std::string problem;
    try { file = std::make_shared<media::MediaFile>(item->path, engine); }
    catch (const media::FileError& error) { problem = error.what(); }
    catch (const std::exception&) { problem = "unsupported"; }
    Later([=, this] {
      if (!*alive) return;
      reading_ = false;
      if (file) item->Learn(*file);
      else if (item != current_ && !item->known) { item->state = State::Failed; item->unreadable = true; item->problem = problem; }
      PaintList();
      PaintFoot();
      ReadNext();
    });
  }).detach();
}

// A new choice for the open file. Its preview follows at once.
void FilePage::Changed() {
  if (painting_ || !current_) return;
  current_->Reopen();
  if (preview_ && !opening_) preview_->SetMix(current_->levels.Mix());
  PaintRow(*current_);
  PaintFoot();
}
void FilePage::UseForAll() {
  if (!current_) return;
  for (const auto& item : items_) {
    if (item == current_ || item->unreadable || item->Busy()) continue;
    item->levels = current_->levels;
    item->audio_only = current_->audio_only;
    item->Reopen();
  }
  PaintList();
  PaintFoot();
}

void FilePage::Launch(const std::filesystem::path& path, bool folder) {
  GFile* file = g_file_new_for_path(path.c_str());
  GtkFileLauncher* launcher = gtk_file_launcher_new(file);
  if (folder) gtk_file_launcher_open_containing_folder(launcher, Window(), nullptr, nullptr, nullptr);
  else gtk_file_launcher_launch(launcher, Window(), nullptr, nullptr, nullptr);
  g_object_unref(launcher);
  g_object_unref(file);
}

GtkWidget* FilePage::Choice(std::initializer_list<std::pair<const char*, const char*>> names, int selected, const char* label, std::function<void(int)> chosen, bool tall) {
  GtkWidget* group = adw_toggle_group_new();
  for (const auto& [icon, name] : names) {
    AdwToggle* toggle = adw_toggle_new();
    if (tall) {
      // One below the other: names of any length fit in the panel.
      GtkWidget* box = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 12);
      for (auto edge : {gtk_widget_set_margin_top, gtk_widget_set_margin_bottom}) edge(box, 7);
      gtk_widget_set_margin_start(box, 6);
      GtkWidget* image = Icon(icon);
      gtk_image_set_pixel_size(GTK_IMAGE(image), 18);
      gtk_box_append(GTK_BOX(box), image);
      gtk_box_append(GTK_BOX(box), gtk_label_new(name));
      adw_toggle_set_child(toggle, box);
    } else {
      adw_toggle_set_icon_name(toggle, icon);
      adw_toggle_set_label(toggle, name);
    }
    adw_toggle_group_add(ADW_TOGGLE_GROUP(group), toggle);
  }
  if (tall) gtk_orientable_set_orientation(GTK_ORIENTABLE(group), GTK_ORIENTATION_VERTICAL);
  adw_toggle_group_set_homogeneous(ADW_TOGGLE_GROUP(group), TRUE);
  adw_toggle_group_set_active(ADW_TOGGLE_GROUP(group), static_cast<guint>(selected));
  SetName(group, label);
  struct Data { FilePage* self; std::function<void(int)> chosen; };
  g_signal_connect_data(group, "notify::active", G_CALLBACK(+[](AdwToggleGroup* g, GParamSpec*, gpointer pointer) {
    auto* data = static_cast<Data*>(pointer);
    if (const guint now = adw_toggle_group_get_active(g); !data->self->painting_ && now != GTK_INVALID_LIST_POSITION) data->chosen(static_cast<int>(now));
  }), new Data{this, std::move(chosen)}, +[](gpointer data, GClosure*) { delete static_cast<Data*>(data); }, G_CONNECT_DEFAULT);
  return group;
}

// The player: the picture, its controls, before and after, and trimming on the same timeline.
void FilePage::ShowPlayer() {
  if (!stage_ || !current_) return;
  painting_ = true;
  picture_ = play_ = seek_ = time_ = nullptr;
  const Item& item = *current_;
  GtkWidget* part = Column(12);
  picture_ = gtk_picture_new();
  gtk_picture_set_can_shrink(GTK_PICTURE(picture_), TRUE);
  gtk_picture_set_content_fit(GTK_PICTURE(picture_), GTK_CONTENT_FIT_CONTAIN);
  gtk_accessible_update_state(GTK_ACCESSIBLE(picture_), GTK_ACCESSIBLE_STATE_HIDDEN, TRUE, -1);
  GtkWidget* screen = gtk_overlay_new();
  gtk_overlay_set_child(GTK_OVERLAY(screen), Screen(picture_));
  if (item.known && !item.video) {
    GtkWidget* cover = Column(12);
    gtk_widget_set_valign(cover, GTK_ALIGN_CENTER);
    gtk_box_append(GTK_BOX(cover), Badge("audio-x-generic-symbolic", 72));
    GtkWidget* name = Label(item.path.filename().string(), "heading", false);
    gtk_label_set_ellipsize(GTK_LABEL(name), PANGO_ELLIPSIZE_MIDDLE);
    gtk_label_set_xalign(GTK_LABEL(name), .5F);
    gtk_box_append(GTK_BOX(cover), name);
    gtk_overlay_add_overlay(GTK_OVERLAY(screen), cover);
  } else if (item.picture) gtk_picture_set_paintable(GTK_PICTURE(picture_), GDK_PAINTABLE(item.picture));  // until the real one is drawn
  gtk_box_append(GTK_BOX(part), screen);
  if (file_ && item.known) {
    if (preview_ && item.video) preview_->Seek(position_);  // draws the current picture again
    gtk_box_append(GTK_BOX(part), Controls());
    GtkWidget* under = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 10);
    GtkWidget* compare = Choice({{"audio-speakers-symbolic", L("Original", "الأصل")}, {kFilterIcon, L("Filtered", "بعد الترشيح")}}, preview_ && preview_->Original() ? 0 : 1, L("Sound", "الصوت"),
                                [this](int i) { if (preview_) preview_->SetOriginal(i == 0); });
    gtk_widget_set_hexpand(compare, TRUE);
    gtk_box_append(GTK_BOX(under), compare);
    gtk_box_append(GTK_BOX(part), under);
    if (file_->Duration() >= 2 * kSecond) {
      GtkWidget* show = gtk_revealer_new();
      gtk_revealer_set_child(GTK_REVEALER(show), Trim());
      gtk_revealer_set_reveal_child(GTK_REVEALER(show), trim_open_);
      GtkWidget* open = gtk_toggle_button_new();
      GtkWidget* content = adw_button_content_new();
      adw_button_content_set_icon_name(ADW_BUTTON_CONTENT(content), "edit-cut-symbolic");
      adw_button_content_set_label(ADW_BUTTON_CONTENT(content), L("Trim", "قص"));
      gtk_button_set_child(GTK_BUTTON(open), content);
      SetName(open, L("Trim", "قص"));
      gtk_toggle_button_set_active(GTK_TOGGLE_BUTTON(open), trim_open_);
      On(open, "toggled", [this, open, show] { trim_open_ = gtk_toggle_button_get_active(GTK_TOGGLE_BUTTON(open)); gtk_revealer_set_reveal_child(GTK_REVEALER(show), trim_open_); });
      gtk_box_append(GTK_BOX(under), open);
      gtk_box_append(GTK_BOX(part), show);
    }
  } else {
    GtkWidget* spinner = adw_spinner_new();
    gtk_widget_set_size_request(spinner, 32, 32);
    gtk_widget_set_halign(spinner, GTK_ALIGN_CENTER);
    gtk_widget_set_valign(spinner, GTK_ALIGN_CENTER);
    gtk_overlay_add_overlay(GTK_OVERLAY(screen), spinner);
  }
  adw_bin_set_child(ADW_BIN(stage_), part);
  gtk_widget_set_sensitive(stage_, !opening_);
  painting_ = false;
  Follow();
}

// One panel holds everything that decides what this file's copy becomes.
void FilePage::ShowOptions() {
  if (!options_ || !current_) return;
  painting_ = true;
  const Item& item = *current_;
  GtkWidget* panel = Column(12);
  GtkWidget* modes = Choice({{kFilterIcon, ModeName(1)}, {"io.github.altarafiya.Sukut-sliders-symbolic", ModeName(2)}, {"changes-prevent-symbolic", ModeName(3)}}, item.levels.mode - 1, L("Mode", "الوضع"),
                            [this](int i) { if (current_) { current_->levels.mode = i + 1; RenderLevels(); Changed(); } }, true);
  mix_ = Column(10);
  for (GtkWidget* part : {Label(L("Mode", "الوضع"), "heading"), modes, mix_, Louder(), gtk_separator_new(GTK_ORIENTATION_HORIZONTAL), Label(L("Save as", "الحفظ بصيغة"), "heading")}) gtk_box_append(GTK_BOX(panel), part);
  RenderLevels();
  // The choice stays in its place for a sound file too, so the page doesn't move between files.
  const bool picture = item.keeps_video || !item.known;
  GtkWidget* kinds = Choice({{"video-x-generic-symbolic", L("Video", "مقطع مرئي")}, {"audio-x-generic-symbolic", L("Audio only", "الصوت فقط")}}, picture && !item.audio_only ? 0 : 1, L("Save as", "الحفظ بصيغة"),
                            [this](int i) { if (current_) { current_->audio_only = i == 1; Changed(); } });
  if (!picture) adw_toggle_set_enabled(adw_toggle_group_get_toggle(ADW_TOGGLE_GROUP(kinds), 0), FALSE);
  gtk_box_append(GTK_BOX(panel), kinds);
  if (item.video && item.known && !item.keeps_video) gtk_box_append(GTK_BOX(panel), Label(L("This video type can only be saved as audio.", "لا يمكن حفظ هذا النوع من المقاطع إلا صوتًا."), "dim-label"));
  if (items_.size() > 1) {
    gtk_box_append(GTK_BOX(panel), gtk_separator_new(GTK_ORIENTATION_HORIZONTAL));
    gtk_box_append(GTK_BOX(panel), Pill("edit-copy-symbolic", L("Use for all files", "تطبيقها على كل الملفات"), [this] { UseForAll(); }, false, true));
  }
  adw_bin_set_child(ADW_BIN(options_), panel);
  painting_ = false;
}

// Time runs from left to right in every language, as in other players.
GtkWidget* FilePage::Controls() {
  GtkWidget* row = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 10);
  gtk_widget_set_direction(row, GTK_TEXT_DIR_LTR);
  play_ = gtk_button_new_from_icon_name("media-playback-start-symbolic");
  AddClasses(play_, {"circular", "suggested-action"});
  gtk_widget_set_valign(play_, GTK_ALIGN_CENTER);
  On(play_, "clicked", [this] {
    if (!preview_ || !current_) return;
    if (preview_->Playing()) { preview_->Pause(); position_ = preview_->Position(); Follow(); return; }
    if (position_ < current_->start || position_ >= current_->end - kSecond / 10) { position_ = current_->start; preview_->Seek(current_->start); }
    preview_->Play();
    if (!tick_) tick_ = g_timeout_add(100, +[](gpointer self) -> gboolean { static_cast<FilePage*>(self)->Follow(); return static_cast<FilePage*>(self)->tick_ ? G_SOURCE_CONTINUE : G_SOURCE_REMOVE; }, this);
    Follow();
  });
  seek_ = gtk_scale_new_with_range(GTK_ORIENTATION_HORIZONTAL, 0, std::max(1.0, static_cast<double>(file_->Duration()) / 1e9), .1);
  gtk_widget_set_direction(seek_, GTK_TEXT_DIR_LTR);
  gtk_range_set_increments(GTK_RANGE(seek_), 5, 15);
  gtk_scale_set_draw_value(GTK_SCALE(seek_), FALSE);
  gtk_widget_set_hexpand(seek_, TRUE);
  SetName(seek_, L("Position", "الموضع"));
  g_signal_connect(seek_, "change-value", G_CALLBACK(+[](GtkRange*, GtkScrollType, double value, gpointer pointer) -> gboolean {
    auto* self = static_cast<FilePage*>(pointer);
    if (!self->preview_ || !self->file_) return FALSE;
    self->position_ = std::clamp<std::int64_t>(static_cast<std::int64_t>(value * 1e9), 0, self->file_->Duration());
    if (self->preview_->Playing()) { self->preview_->Pause(); self->resume_ = true; }
    self->preview_->Seek(self->position_);
    self->PaintTime();
    // Playing goes on shortly after the last move.
    if (self->release_) g_source_remove(self->release_);
    self->release_ = g_timeout_add(300, +[](gpointer again) -> gboolean {
      auto* s = static_cast<FilePage*>(again);
      s->release_ = 0;
      if (s->resume_ && s->preview_) s->preview_->Play();
      s->resume_ = false;
      return G_SOURCE_REMOVE;
    }, self);
    return FALSE;
  }), this);
  time_ = Label("", "dim-label", false);
  gtk_widget_add_css_class(time_, "numeric");
  gtk_widget_set_direction(time_, GTK_TEXT_DIR_LTR);
  const std::string widest = media::TimeText(file_->Duration()) + " / " + media::TimeText(file_->Duration());
  gtk_label_set_width_chars(GTK_LABEL(time_), static_cast<int>(widest.size()));
  gtk_label_set_xalign(GTK_LABEL(time_), 1);
  for (GtkWidget* part : {play_, seek_, time_}) gtk_box_append(GTK_BOX(row), part);
  return row;
}

std::string FilePage::Decibels(int db, bool mutes) const { return mutes && db <= -21 ? L("Mute", "كتم") : (db > 0 ? "+" : "") + std::to_string(db) + " dB"; }

GtkWidget* FilePage::Level(const char* name, double least, double most, double value, std::function<std::string(int)> text, std::function<void(int)> commit) {
  GtkWidget* part = Column(2);
  GtkWidget* head = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 8);
  GtkWidget* title = Label(name, nullptr, false);
  gtk_widget_set_hexpand(title, TRUE);
  GtkWidget* shown = Label(text(static_cast<int>(value)), "numeric", false);
  gtk_widget_set_direction(shown, GTK_TEXT_DIR_LTR);
  gtk_box_append(GTK_BOX(head), title);
  gtk_box_append(GTK_BOX(head), shown);
  GtkWidget* scale = gtk_scale_new_with_range(GTK_ORIENTATION_HORIZONTAL, least, most, 1);
  gtk_scale_set_draw_value(GTK_SCALE(scale), FALSE);
  gtk_range_set_value(GTK_RANGE(scale), value);
  SetName(scale, name);
  struct Data { FilePage* self; GtkWidget *shown, *scale; std::function<std::string(int)> text; std::function<void(int)> commit; guint wait = 0; };
  auto* data = new Data{this, shown, scale, std::move(text), std::move(commit)};
  g_signal_connect_data(scale, "value-changed", G_CALLBACK(+[](GtkRange* range, gpointer pointer) {
    auto* d = static_cast<Data*>(pointer);
    gtk_label_set_text(GTK_LABEL(d->shown), d->text(static_cast<int>(std::lround(gtk_range_get_value(range)))).c_str());
    if (d->self->painting_) return;
    if (d->wait) g_source_remove(d->wait);
    d->wait = g_timeout_add(220, +[](gpointer again) -> gboolean {
      auto* s = static_cast<Data*>(again);
      s->wait = 0;
      s->commit(static_cast<int>(std::lround(gtk_range_get_value(GTK_RANGE(s->scale)))));
      return G_SOURCE_REMOVE;
    }, d);
  }), data, +[](gpointer pointer, GClosure*) { auto* d = static_cast<Data*>(pointer); if (d->wait) g_source_remove(d->wait); delete d; }, G_CONNECT_DEFAULT);
  g_object_set_data(G_OBJECT(part), "scale", scale);
  gtk_box_append(GTK_BOX(part), head);
  gtk_box_append(GTK_BOX(part), scale);
  return part;
}

// Amplification for this file: a switch, and the level while it is on. It is heard at once and goes into the copy.
GtkWidget* FilePage::Louder() {
  GtkWidget* part = Column(4);
  GtkWidget* head = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 10);
  const char* name = L("Audio amplification", "تضخيم الصوت");
  GtkWidget* title = Label(name, nullptr, false);
  gtk_widget_set_hexpand(title, TRUE);
  GtkWidget* toggle = gtk_switch_new();
  gtk_widget_set_valign(toggle, GTK_ALIGN_CENTER);
  gtk_switch_set_active(GTK_SWITCH(toggle), current_->levels.louder);
  SetName(toggle, name);
  gtk_box_append(GTK_BOX(head), Icon("audio-volume-high-symbolic", "accent-text"));
  gtk_box_append(GTK_BOX(head), title);
  gtk_box_append(GTK_BOX(head), toggle);
  GtkWidget* level = Level(L("Level", "المستوى"), 1, 20, current_->levels.boost, [this](int db) { return Decibels(db, false); }, [this](int db) { if (current_) { current_->levels.boost = db; Changed(); } });
  gtk_widget_set_visible(level, current_->levels.louder);
  g_object_set_data(G_OBJECT(toggle), "level", level);
  g_signal_connect(toggle, "notify::active", G_CALLBACK(+[](GtkSwitch* one, GParamSpec*, gpointer pointer) {
    auto* self = static_cast<FilePage*>(pointer);
    if (self->painting_ || !self->current_) return;
    self->current_->levels.louder = gtk_switch_get_active(one);
    gtk_widget_set_visible(GTK_WIDGET(g_object_get_data(G_OBJECT(one), "level")), self->current_->levels.louder);
    self->Changed();
  }), this);
  gtk_box_append(GTK_BOX(part), head);
  gtk_box_append(GTK_BOX(part), level);
  return part;
}

void FilePage::RenderLevels() {
  if (!mix_) return;
  while (GtkWidget* child = gtk_widget_get_first_child(mix_)) gtk_box_remove(GTK_BOX(mix_), child);
  gtk_widget_set_visible(mix_, current_ && current_->levels.mode == 2);
  if (!current_ || current_->levels.mode != 2) return;
  auto& levels = current_->levels;
  if (!levels.advanced) {
    gtk_box_append(GTK_BOX(mix_), Level(L("Background sounds", "أصوات الخلفية"), -20, 10, levels.background, [this](int db) { return Decibels(db, false); }, [this](int db) { if (current_) { current_->levels.background = db; Changed(); } }));
    return;
  }
  const char* names[] = {L("Voice", "الصوت البشري"), L("Music", "الموسيقى"), L("Background", "الخلفية")};
  for (int i = 0; i < 3; ++i)
    gtk_box_append(GTK_BOX(mix_), Level(names[i], -21, 10, levels.stems[i], [this](int db) { return Decibels(db, true); }, [this, i](int db) { if (current_) { current_->levels.stems[i] = db; Changed(); } }));
}

GtkWidget* FilePage::Trim() {
  const int seconds = static_cast<int>(file_->Duration() / kSecond);
  const auto label = [this] { Changed(); };
  const auto clock = [](int s) { return media::TimeText(s * kSecond); };
  const auto put = [this](GtkWidget* part, double value) { const bool before = painting_; painting_ = true; gtk_range_set_value(GTK_RANGE(g_object_get_data(G_OBJECT(part), "scale")), value); painting_ = before; };
  GtkWidget* box = Column(8);
  auto first = std::make_shared<GtkWidget*>(nullptr), last = std::make_shared<GtkWidget*>(nullptr);
  *first = Level(L("Start", "البداية"), 0, seconds, static_cast<double>(current_->start / kSecond), clock, [=, this](int s) {
    if (!file_ || !preview_ || !current_) return;
    const auto at = std::clamp<std::int64_t>(s, 0, std::max<std::int64_t>(0, current_->end / kSecond - 1));
    put(*first, static_cast<double>(at));
    current_->start = position_ = at * kSecond;
    label();
    preview_->Seek(current_->start);
    PaintTime();
    if (!current_->SavesVideo() || at == 0) return;
    // Show the point that will really be used when the picture is kept.
    std::thread([this, alive = alive_, file = file_, wanted = current_->start, first, put, label] {
      const auto cut = file->VideoCut(wanted);
      Later([=, this] {
        if (!*alive || file_ != file || !current_ || current_->start != wanted || !current_->SavesVideo() || !preview_ || !seek_) return;
        current_->start = position_ = cut;
        put(*first, static_cast<double>(cut / kSecond));
        label();
        preview_->Seek(cut);
        PaintTime();
      });
    }).detach();
  });
  *last = Level(L("End", "النهاية"), 0, seconds, static_cast<double>(current_->end / kSecond), clock, [=, this](int s) {
    if (!file_ || !current_) return;
    const int at = std::clamp(s, std::min(seconds, static_cast<int>(current_->start / kSecond) + 1), seconds);
    put(*last, at);
    current_->end = at == seconds ? file_->Duration() : at * kSecond;
    label();
  });
  for (GtkWidget* part : {*first, *last}) {
    gtk_widget_set_direction(GTK_WIDGET(g_object_get_data(G_OBJECT(part), "scale")), GTK_TEXT_DIR_LTR);
    gtk_box_append(GTK_BOX(box), part);
  }
  if (file_->KeepsVideo()) gtk_box_append(GTK_BOX(box), Label(L("The start moves to the nearest earlier point where the picture can be cut.", "تنتقل البداية إلى أقرب نقطة سابقة يمكن قص الصورة عندها."), "dim-label"));
  return box;
}

// ----- playing --------------------------------------------------------------

void FilePage::Follow() {
  bool playing = preview_ && preview_->Playing();
  if (playing && current_) {
    position_ = preview_->Position();
    if (position_ >= current_->end) { preview_->Pause(); position_ = current_->end; playing = false; }
  }
  if (!playing && !resume_ && tick_) { const guint tick = tick_; tick_ = 0; g_source_remove(tick); }
  if (play_) {
    gtk_button_set_icon_name(GTK_BUTTON(play_), playing || resume_ ? "media-playback-pause-symbolic" : "media-playback-start-symbolic");
    Name(play_, playing || resume_ ? L("Pause", "إيقاف مؤقت") : L("Play", "تشغيل"));
  }
  PaintTime();
}

void FilePage::PaintTime() {
  if (!seek_ || !time_ || !file_) return;
  gtk_range_set_value(GTK_RANGE(seek_), static_cast<double>(position_) / 1e9);
  gtk_label_set_text(GTK_LABEL(time_), (media::TimeText(position_) + " / " + media::TimeText(file_->Duration())).c_str());
}

void FilePage::Leave() {
  resume_ = false;
  if (preview_ && preview_->Playing()) { preview_->Pause(); position_ = preview_->Position(); }
  Follow();
}

void FilePage::Release() {
  ++turn_;
  resume_ = false;
  if (release_) { g_source_remove(release_); release_ = 0; }
  if (tick_) { g_source_remove(tick_); tick_ = 0; }
  preview_.reset();
  file_.reset();
}

// ----- opening and saving ---------------------------------------------------

void FilePage::Choose() {
  Leave();
  GtkFileDialog* dialog = gtk_file_dialog_new();
  gtk_file_dialog_set_title(dialog, L("Choose files", "اختيار ملفات"));
  GtkFileFilter* filter = gtk_file_filter_new();
  gtk_file_filter_set_name(filter, L("Videos and audio", "مقاطع مرئية وصوتيات"));
  for (const char* type : {"video/*", "audio/*", "application/ogg"}) gtk_file_filter_add_mime_type(filter, type);
  GListStore* filters = g_list_store_new(GTK_TYPE_FILE_FILTER);
  g_list_store_append(filters, filter);
  gtk_file_dialog_set_filters(dialog, G_LIST_MODEL(filters));
  g_object_unref(filters);
  g_object_unref(filter);
  struct Data { FilePage* self; std::shared_ptr<bool> alive; };
  gtk_file_dialog_open_multiple(dialog, Window(), nullptr, +[](GObject* source, GAsyncResult* result, gpointer pointer) {
    std::unique_ptr<Data> data(static_cast<Data*>(pointer));
    GListModel* files = gtk_file_dialog_open_multiple_finish(GTK_FILE_DIALOG(source), result, nullptr);
    if (!files) return;
    std::vector<std::filesystem::path> paths;
    for (guint i = 0; i < g_list_model_get_n_items(files); ++i) {
      auto* file = G_FILE(g_list_model_get_item(files, i));
      if (gchar* path = g_file_get_path(file)) { paths.emplace_back(path); g_free(path); }
      g_object_unref(file);
    }
    g_object_unref(files);
    if (!*data->alive) return;
    if (!paths.empty()) data->self->Add(paths);
    else { data->self->problem_ = "unavailable"; data->self->PaintProblem(); }
  }, new Data{this, alive_});
  g_object_unref(dialog);
}

// Opens one recording of the list in the player. The page keeps its shape: the earlier picture stays,
// greyed out, until the new one is ready.
void FilePage::Select(const std::shared_ptr<Item>& item) {
  if ((item == current_ && (file_ || opening_)) || item->unreadable || std::find(items_.begin(), items_.end(), item) == items_.end()) return;
  const bool first = !current_ || !stage_;
  Leave();
  Release();
  const unsigned turn = turn_;
  const auto path = item->path;
  current_ = item;
  problem_.clear();
  opening_ = true;
  trim_open_ = test_trim_;
  position_ = item->start;
  if (first) Render();
  else {
    PaintProblem();
    PaintList();
    if (item->known) ShowOptions();
    gtk_widget_set_sensitive(stage_, FALSE);
    PaintFoot();
  }
  std::thread([this, turn, path, item, alive = alive_, engine = host_.engine] {
    std::shared_ptr<media::MediaFile> file;
    std::string problem;
    try { file = std::make_shared<media::MediaFile>(path, engine); }
    catch (const media::FileError& error) { problem = error.what(); }
    catch (const std::exception&) { problem = "unsupported"; }
    Later([=, this] {
      if (!*alive || turn != turn_) return;
      opening_ = false;
      std::string trouble = problem;
      if (file) {
        item->Learn(*file);
        position_ = item->start;
        trim_open_ = trim_open_ || !item->Whole();
        media::Preview::Events events;
        events.picture = [this](std::shared_ptr<media::Preview::Picture> p) {
          if (!picture_) return;
          auto* keep = new std::shared_ptr<media::Preview::Picture>(p);
          GBytes* bytes = g_bytes_new_with_free_func(p->rgba.data(), p->rgba.size(), +[](gpointer data) { delete static_cast<std::shared_ptr<media::Preview::Picture>*>(data); }, keep);
          GdkTexture* texture = gdk_memory_texture_new(p->width, p->height, GDK_MEMORY_R8G8B8A8, bytes, static_cast<gsize>(p->width) * 4);
          g_bytes_unref(bytes);
          gtk_picture_set_paintable(GTK_PICTURE(picture_), GDK_PAINTABLE(texture));
          if (current_ && !current_->picture) { current_->picture = GDK_TEXTURE(g_object_ref(texture)); PaintRow(*current_); }
          g_object_unref(texture);
        };
        events.changed = [this] { if (preview_ && !preview_->Playing()) position_ = preview_->Position(); Follow(); };
        events.failed = [this](const std::string& why) {
          // Not from inside the player's own message.
          Later([this, why, alive_now = alive_, at = turn_] { if (*alive_now && at == turn_) { Release(); Unreadable(why); } });
        };
        try {
          preview_ = std::make_unique<media::Preview>(file, item->levels.Mix(), host_.live_output ? host_.live_output() : "", std::move(events), host_.sink);
          file_ = file;
          if (position_ > 0) preview_->Seek(position_);
        } catch (const media::FileError& error) { trouble = error.what(); }
      }
      if (file_) { ShowPlayer(); ShowOptions(); PaintList(); PaintFoot(); }
      else Unreadable(trouble);
      ReadNext();
    });
  }).detach();
}

// One file alone goes back to the start with the reason. In a longer list the file keeps its place and says why.
void FilePage::Unreadable(const std::string& why) {
  const auto item = std::exchange(current_, nullptr);
  if (items_.size() <= 1 || !item) { items_.clear(); problem_ = why; Render(); return; }
  item->state = State::Failed;
  item->unreadable = true;
  item->problem = why;
  const auto at = std::find(items_.begin(), items_.end(), item);
  if (auto next = Next(static_cast<std::size_t>(at - items_.begin()))) Select(next);
  else Render();
}

// Puts files in line to be filtered. One file alone gets a name and a place. In a list, the folder is
// asked for once and each copy gets its own name there.
void FilePage::Begin(std::vector<std::shared_ptr<Item>> items) {
  std::erase_if(items, [this](const auto& x) { return x->Busy() || x->unreadable || std::find(items_.begin(), items_.end(), x) == items_.end(); });
  if (items.empty()) return;
  Leave();
  if (items_.size() > 1) {
    if (folder_.empty() || !std::filesystem::is_directory(folder_)) { PickFolder(items); return; }
    Line(items, {});
    return;
  }
  const auto item = items.front();
  if (!file_) return;
  struct Data { FilePage* self; std::shared_ptr<bool> alive; std::shared_ptr<Item> item; std::string ending; };
  const std::string ending = file_->Ending(item->SavesVideo());
  GtkFileDialog* dialog = gtk_file_dialog_new();
  gtk_file_dialog_set_title(dialog, L("Save a copy", "حفظ نسخة"));
  gtk_file_dialog_set_initial_name(dialog, (media::SuggestedName(item->path.filename().string()) + ending).c_str());
  gtk_file_dialog_save(dialog, Window(), nullptr, +[](GObject* source, GAsyncResult* result, gpointer pointer) {
    std::unique_ptr<Data> data(static_cast<Data*>(pointer));
    GFile* file = gtk_file_dialog_save_finish(GTK_FILE_DIALOG(source), result, nullptr);
    if (!file) return;
    gchar* path = g_file_get_path(file);
    g_object_unref(file);
    if (*data->alive) {
      std::string target = path ? path : "";
      // Outside a sandbox the ending can be corrected; a portal allows only the chosen name.
      if (!target.empty() && !g_str_has_suffix(target.c_str(), data->ending.c_str()) && !g_str_has_prefix(target.c_str(), "/run/")) target += data->ending;
      if (target.empty()) { data->self->problem_ = "save_failed"; data->self->PaintProblem(); }
      else data->self->Line({data->item}, target);
    }
    g_free(path);
  }, new Data{this, alive_, item, ending});
  g_object_unref(dialog);
}

// `then` starts in the chosen folder.
void FilePage::PickFolder(std::vector<std::shared_ptr<Item>> then) {
  struct Data { FilePage* self; std::shared_ptr<bool> alive; std::vector<std::shared_ptr<Item>> then; };
  GtkFileDialog* dialog = gtk_file_dialog_new();
  gtk_file_dialog_set_title(dialog, L("Choose a folder for the copies", "اختر مجلدًا للنسخ"));
  gtk_file_dialog_select_folder(dialog, Window(), nullptr, +[](GObject* source, GAsyncResult* result, gpointer pointer) {
    std::unique_ptr<Data> data(static_cast<Data*>(pointer));
    GFile* folder = gtk_file_dialog_select_folder_finish(GTK_FILE_DIALOG(source), result, nullptr);
    if (!folder) return;
    gchar* path = g_file_get_path(folder);
    g_object_unref(folder);
    if (*data->alive) {
      if (path) { data->self->folder_ = path; data->self->PaintFoot(); data->self->Line(data->then, {}); }
      else { data->self->problem_ = "save_failed"; data->self->PaintProblem(); }
    }
    g_free(path);
  }, new Data{this, alive_, std::move(then)});
  g_object_unref(dialog);
}

void FilePage::Line(const std::vector<std::shared_ptr<Item>>& items, const std::filesystem::path& target) {
  for (const auto& item : items) {
    if (item->Busy() || item->unreadable || std::find(items_.begin(), items_.end(), item) == items_.end()) continue;
    item->state = State::Waiting;
    item->problem.clear();
    item->target = target;
    item->job = std::make_shared<Job>();
  }
  problem_.clear();
  PaintProblem();
  PaintList();
  PaintFoot();
  Work();
}

void FilePage::Cancel(const std::shared_ptr<Item>& item) {
  if (item->state == State::Waiting) { item->state = State::Ready; item->job.reset(); }
  else if (item->job) item->job->cancel = true;
  PaintList();
  PaintFoot();
}

// Makes the copies one after the other. More files can join the line meanwhile.
void FilePage::Work() {
  if (working_) return;
  const auto next = std::find_if(items_.begin(), items_.end(), [](const auto& x) { return x->state == State::Waiting; });
  if (next == items_.end()) {
    if (auto stopped = std::exchange(stopped_, nullptr)) stopped();
    return;
  }
  if (writer_.joinable()) writer_.join();
  working_ = true;
  const auto item = *next;
  item->state = State::Saving;
  PaintRow(*item);
  PaintFoot();
  if (!progress_) progress_ = g_timeout_add(150, +[](gpointer self) -> gboolean {
    static_cast<FilePage*>(self)->PaintProgress();
    if (static_cast<FilePage*>(self)->working_) return G_SOURCE_CONTINUE;
    static_cast<FilePage*>(self)->progress_ = 0;
    return G_SOURCE_REMOVE;
  }, this);
  // The thread gets its own copy of the facts; the item itself changes only on the main loop.
  writer_ = std::thread([this, item, job = item->job, path = item->path, known = item->known, start = item->start, end = item->end, audio = item->audio_only, mix = item->levels.Mix(),
                         target = item->target, folder = folder_, alive = alive_, engine = host_.engine, note = host_.keep_note ? Note() : std::filesystem::path()]() mutable {
    std::error_code code;
    std::string problem;
    std::shared_ptr<media::MediaFile> file;
    try {
      file = std::make_shared<media::MediaFile>(path, engine);
      const bool video = file->KeepsVideo() && !audio;
      if (target.empty()) target = media::FreeName(folder, path.filename().string(), file->Ending(video));
      if (!note.empty()) {
        g_mkdir_with_parents(note.parent_path().c_str(), 0700);
        g_file_set_contents(note.c_str(), (target.string() + ".sukut-part").c_str(), -1, nullptr);
      }
      file->Save(target, start, known ? end : file->Duration(), video, mix, [&](double part) { job->part = part; return !job->cancel; });
    } catch (const media::FileError& error) { problem = error.what(); }
    catch (const std::exception&) { problem = "save_failed"; }
    if (!note.empty()) std::filesystem::remove(note, code);
    Later([=, this] {
      if (!*alive) return;
      working_ = false;
      if (file) item->Learn(*file);
      item->job.reset();
      item->state = problem.empty() ? State::Saved : problem == "cancelled" ? State::Ready : State::Failed;
      item->problem = problem == "cancelled" ? "" : problem;
      if (problem.empty()) {
        item->saved = target;
        if (page_) gtk_accessible_announce(GTK_ACCESSIBLE(page_), L("Your copy is ready", "نسختك جاهزة"), GTK_ACCESSIBLE_ANNOUNCEMENT_PRIORITY_MEDIUM);
      }
      PaintList();
      PaintFoot();
      Work();
    });
  });
}

void FilePage::AskToStop(std::function<void()> stopped) {
  if (!Saving()) { stopped(); return; }
  AdwDialog* dialog = adw_alert_dialog_new(L("Stop saving?", "هل تريد إيقاف الحفظ؟"), L("The unfinished copy will be removed. Your original stays as it is.", "ستُحذف النسخة غير المكتملة، ويبقى الأصل كما هو."));
  adw_alert_dialog_add_responses(ADW_ALERT_DIALOG(dialog), "keep", L("Keep saving", "متابعة الحفظ"), "stop", L("Stop", "إيقاف"), nullptr);
  adw_alert_dialog_set_response_appearance(ADW_ALERT_DIALOG(dialog), "stop", ADW_RESPONSE_DESTRUCTIVE);
  adw_alert_dialog_set_default_response(ADW_ALERT_DIALOG(dialog), "keep");
  adw_alert_dialog_set_close_response(ADW_ALERT_DIALOG(dialog), "keep");
  struct Data { FilePage* self; std::shared_ptr<bool> alive; std::function<void()> stopped; };
  g_signal_connect_data(dialog, "response::stop", G_CALLBACK(+[](AdwAlertDialog*, const char*, gpointer pointer) {
    auto* data = static_cast<Data*>(pointer);
    if (!*data->alive) return;
    if (!data->self->Saving()) { data->stopped(); return; }  // it finished meanwhile
    data->self->stopped_ = data->stopped;
    for (const auto& item : data->self->items_) data->self->Cancel(item);
  }), new Data{this, alive_, std::move(stopped)}, +[](gpointer pointer, GClosure*) { delete static_cast<Data*>(pointer); }, G_CONNECT_DEFAULT);
  adw_dialog_present(dialog, page_);
}

}  // namespace sukut::window
