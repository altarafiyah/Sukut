#include "window/Window.h"
#include "window/AppIcon.h"

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <memory>

#include <malloc.h>
#include <sys/wait.h>

#include "audio/Sandbox.h"
#include "window/Style.h"
#include "window/Widgets.h"

#ifndef SUKUT_VERSION
#define SUKUT_VERSION "0.4.0"
#endif

namespace sukut::window {
namespace {

constexpr const char* kAppId = "io.github.altarafiya.Sukut";
constexpr const char* kModeIcons[4] = {"system-shutdown-symbolic", "io.github.altarafiya.Sukut-music-filter-symbolic",
                                       "io.github.altarafiya.Sukut-sliders-symbolic", "changes-prevent-symbolic"};
constexpr const char* kBufferIcons[5] = {"io.github.altarafiya.Sukut-lightning-symbolic", "io.github.altarafiya.Sukut-sliders-symbolic",
                                         "io.github.altarafiya.Sukut-clock-symbolic","io.github.altarafiya.Sukut-brain-symbolic","audio-volume-high-symbolic"};

std::string Gain(int db) { if(db<=-21)return "−∞ dB"; return (db > 0 ? "+" : "") + std::to_string(db) + " dB"; }

std::string Lower(std::string text) {
  for (auto& c : text) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
  return text;
}

// A horizontal scale whose value is committed on release (pointer) or after a
// short pause (keyboard, wheel), like Windows' ReleasedSlider.
struct CommitState {
  std::function<void(int)> changed, committed;
  const bool* applying = nullptr;
  bool pressed = false;
  guint pause = 0;
  GtkWidget* scale = nullptr;
};

GtkWidget* CommitScale(double min, double max, const bool* applying, std::function<void(int)> changed, std::function<void(int)> committed) {
  GtkWidget* scale = gtk_scale_new_with_range(GTK_ORIENTATION_HORIZONTAL, min, max, 1);
  gtk_scale_set_draw_value(GTK_SCALE(scale), FALSE);
  gtk_range_set_round_digits(GTK_RANGE(scale), 0);
  gtk_scale_set_digits(GTK_SCALE(scale), 0);
  gtk_range_set_increments(GTK_RANGE(scale), 1, 5);

  gtk_widget_set_hexpand(scale, TRUE);
  auto* state = new CommitState{std::move(changed), std::move(committed), applying, false, 0, scale};
  g_object_set_data_full(G_OBJECT(scale), "commit", state, [](gpointer data) {
    auto* s = static_cast<CommitState*>(data);
    if (s->pause) g_source_remove(s->pause);
    delete s;
  });
  g_signal_connect(scale, "value-changed", G_CALLBACK(+[](GtkRange* range, gpointer data) {
    auto* s = static_cast<CommitState*>(data);
    if (*s->applying) return;
    const int value = static_cast<int>(std::lround(gtk_range_get_value(range)));
    if (s->changed) s->changed(value);
    if (s->pressed) return;
    if (s->pause) g_source_remove(s->pause);
    s->pause = g_timeout_add(500, [](gpointer d) -> gboolean {
      auto* st = static_cast<CommitState*>(d);
      st->pause = 0;
      st->committed(static_cast<int>(std::lround(gtk_range_get_value(GTK_RANGE(st->scale)))));
      return G_SOURCE_REMOVE;
    }, s);
  }), state);
  GtkEventController* legacy = gtk_event_controller_legacy_new();
  gtk_event_controller_set_propagation_phase(legacy, GTK_PHASE_CAPTURE);
  g_signal_connect(legacy, "event", G_CALLBACK(+[](GtkEventControllerLegacy*, GdkEvent* event, gpointer data) -> gboolean {
    auto* s = static_cast<CommitState*>(data);
    const auto type = gdk_event_get_event_type(event);
    if (type == GDK_BUTTON_PRESS || type == GDK_TOUCH_BEGIN) s->pressed = true;
    if ((type == GDK_BUTTON_RELEASE || type == GDK_TOUCH_END || type == GDK_TOUCH_CANCEL) && s->pressed) {
      s->pressed = false;
      if (s->pause) { g_source_remove(s->pause); s->pause = 0; }
      s->committed(static_cast<int>(std::lround(gtk_range_get_value(GTK_RANGE(s->scale)))));
    }
    return FALSE;
  }), state);
  gtk_widget_add_controller(scale, legacy);
  return scale;
}


GtkWidget* BoxedList() {
  GtkWidget* list = gtk_list_box_new();
  gtk_list_box_set_selection_mode(GTK_LIST_BOX(list), GTK_SELECTION_NONE);
  gtk_widget_add_css_class(list, "boxed-list");
  return list;
}

void Clear(GtkWidget* list) {
  while (GtkWidget* child = gtk_widget_get_first_child(list)) gtk_list_box_remove(GTK_LIST_BOX(list), child);
}

// A row with a radio check at its start; activating the row checks it.
GtkWidget* RadioRow(const std::string& title, const std::string& subtitle, GtkWidget* icon, GtkWidget** check_out, GtkWidget* group) {
  GtkWidget* row = adw_action_row_new();
  adw_preferences_row_set_use_markup(ADW_PREFERENCES_ROW(row), FALSE);
  adw_preferences_row_set_title(ADW_PREFERENCES_ROW(row), title.c_str());
  if (!subtitle.empty()) adw_action_row_set_subtitle(ADW_ACTION_ROW(row), subtitle.c_str());
  GtkWidget* check = gtk_check_button_new();
  gtk_widget_set_valign(check, GTK_ALIGN_CENTER);
  if (group) gtk_check_button_set_group(GTK_CHECK_BUTTON(check), GTK_CHECK_BUTTON(group));
  // Prefixes stack towards the start, so the icon goes in first: radio, icon, title.
  if (icon) adw_action_row_add_prefix(ADW_ACTION_ROW(row), icon);
  adw_action_row_add_prefix(ADW_ACTION_ROW(row), check);
  adw_action_row_set_activatable_widget(ADW_ACTION_ROW(row), check);
  *check_out = check;
  return row;
}

GtkWidget* FindScrolled(GtkWidget* widget) {
  if (GTK_IS_SCROLLED_WINDOW(widget)) return widget;
  for (GtkWidget* child = gtk_widget_get_first_child(widget); child; child = gtk_widget_get_next_sibling(child))
    if (GtkWidget* found = FindScrolled(child)) return found;
  return nullptr;
}

template <typename F>
void Connect(gpointer instance, const char* signal, F* callback, gpointer data) {
  g_signal_connect(instance, signal, G_CALLBACK(callback), data);
}

}  // namespace

SukutWindow::SukutWindow(AdwApplication* app, HostLink* link) : app_(app), link_(link) {
  // The --capture test (no host) never runs adb; it sets the phone state itself.
  if (link_) phone_tools_ = std::make_shared<PhoneTools>();
  window_ = adw_application_window_new(GTK_APPLICATION(app));
  gtk_window_set_title(GTK_WINDOW(window_), "سُكوت · Sukut");
  gtk_window_set_icon_name(GTK_WINDOW(window_), kAppId);
  gtk_window_set_default_size(GTK_WINDOW(window_), 1160, 794);
  gtk_widget_add_css_class(window_, "sukut");
  // The list of outputs and apps refreshes whenever the window becomes active.
  Connect(window_, "notify::is-active", +[](GObject* w, GParamSpec*, gpointer self) {
    if (!gtk_window_is_active(GTK_WINDOW(w))) return;
    static_cast<SukutWindow*>(self)->RefreshSnapAccess();
    static_cast<SukutWindow*>(self)->RefreshCatalog();
  }, this);
  // Minimised: give memory back (audio runs in the host, so this never touches playback).
  Connect(window_, "realize", +[](GtkWidget* w, gpointer) {
    GdkSurface* surface = gtk_native_get_surface(GTK_NATIVE(w));
    g_signal_connect(surface, "notify::state", G_CALLBACK(+[](GObject* s, GParamSpec*, gpointer) {
      if (gdk_toplevel_get_state(GDK_TOPLEVEL(s)) & GDK_TOPLEVEL_STATE_MINIMIZED) malloc_trim(0);
    }), nullptr);
  }, nullptr);
  FilePage::Host files;
  files.engine = DataDir() / "engine";
  files.levels = [this] {
    FilePage::Levels levels;
    levels.mode = std::clamp(selected_mode_, 1, 3);
    levels.background = state_.background_db;
    levels.advanced = state_.advanced_optimized;
    levels.stems[0] = state_.advanced_voice_db;
    levels.stems[1] = state_.advanced_music_db;
    levels.stems[2] = state_.advanced_background_db;
    return levels;
  };
  files.live_output = [this] { return state_.mode != 0 ? state_.output : std::string(); };
  files.keep_note = link_ != nullptr;
  files_ = std::make_unique<FilePage>(std::move(files));
  // A copy that is being saved needs this window, so closing asks first.
  Connect(window_, "close-request", +[](GtkWindow* w, gpointer self) -> gboolean {
    auto& page = static_cast<SukutWindow*>(self)->Files();
    if (!page.Saving()) return FALSE;
    static_cast<SukutWindow*>(self)->ShowPage(Page::Files);
    page.AskToStop([w] { gtk_window_close(w); });
    return TRUE;
  }, this);
  Build();
}

void SukutWindow::Start() {
  if (!link_) return;
  RefreshSnapAccess();
  Poll();
  RefreshCatalog();
  g_timeout_add(1000, [](gpointer self) -> gboolean { static_cast<SukutWindow*>(self)->Poll(); return G_SOURCE_CONTINUE; }, this);
}

// ----- building ------------------------------------------------------------

void SukutWindow::Build() {
  built_ = true;
  built_arabic_ = Ar();
  gtk_widget_set_default_direction(Ar() ? GTK_TEXT_DIR_RTL : GTK_TEXT_DIR_LTR);
  SetClass(window_, "arabic", Ar());
  help_ = nullptr;
  setup_stack_ = nullptr;

  // GNOME's overlay split view: a sidebar button in the sidebar's header hides it;
  // while hidden, the same button in the page header brings it back. Below 600 sp
  // the sidebar floats over the content instead.
  split_ = adw_overlay_split_view_new();
  adw_overlay_split_view_set_min_sidebar_width(ADW_OVERLAY_SPLIT_VIEW(split_), 230);  // room for the title beside its button
  adw_overlay_split_view_set_max_sidebar_width(ADW_OVERLAY_SPLIT_VIEW(split_), 260);
  adw_overlay_split_view_set_sidebar(ADW_OVERLAY_SPLIT_VIEW(split_), BuildSidebar());

  GtkWidget* content = adw_toolbar_view_new();
  GtkWidget* header = adw_header_bar_new();
  content_title_ = adw_window_title_new("", "");
  adw_header_bar_set_title_widget(ADW_HEADER_BAR(header), content_title_);
  sidebar_toggle_ = SidebarToggle(L("Show sidebar", "إظهار الشريط الجانبي"));
  gtk_widget_add_css_class(sidebar_toggle_,"flat");
  adw_header_bar_pack_start(ADW_HEADER_BAR(header), sidebar_toggle_);
  performance_=gtk_button_new();
  auto* head=gtk_box_new(GTK_ORIENTATION_HORIZONTAL,7);
  gtk_box_append(GTK_BOX(head),Icon("io.github.altarafiya.Sukut-brain-symbolic","mode-1"));
  performance_label_=gtk_label_new("");
  gtk_box_append(GTK_BOX(head),performance_label_);
  gtk_button_set_child(GTK_BUTTON(performance_),head);
  gtk_widget_add_css_class(performance_,"smart-pill");
  Name(performance_,L("Engine Performance","أداء المحرّك"));
  Connect(performance_,"clicked",+[](GtkButton*,gpointer self){static_cast<SukutWindow*>(self)->OpenPerformance();},this);
  adw_header_bar_pack_end(ADW_HEADER_BAR(header),performance_);
  help_button_=gtk_button_new_from_icon_name("help-about-symbolic");

  gtk_widget_add_css_class(help_button_, "flat");
  Name(help_button_, L("Audio modes and buffering help", "شرح أوضاع الصوت والتخزين المؤقت"));
  gtk_widget_set_tooltip_text(help_button_, L("Audio help", "دليل الصوت"));
  Connect(help_button_, "clicked", +[](GtkButton*, gpointer self) { static_cast<SukutWindow*>(self)->OpenHelp(); }, this);
  adw_header_bar_pack_end(ADW_HEADER_BAR(header), help_button_);
  adw_toolbar_view_add_top_bar(ADW_TOOLBAR_VIEW(content), header);
  banner_ = adw_banner_new("");
  Connect(banner_, "button-clicked", +[](AdwBanner*, gpointer self) {
    auto* s = static_cast<SukutWindow*>(self);
    if (s->banner_snap_) { s->OpenSnapAccessHelp(); return; }
    if (s->banner_notice_) { s->OpenEasyEffectsHelp(); return; }
    s->error_.clear();
    s->Select(s->selected_mode_);
  }, this);
  adw_toolbar_view_add_top_bar(ADW_TOOLBAR_VIEW(content), banner_);
  pages_ = gtk_stack_new();
  gtk_stack_set_transition_type(GTK_STACK(pages_), GTK_STACK_TRANSITION_TYPE_CROSSFADE);
  gtk_stack_add_named(GTK_STACK(pages_), BuildAudio(), "audio");
  gtk_stack_add_named(GTK_STACK(pages_), files_->Build(Ar()), "files");
  gtk_stack_add_named(GTK_STACK(pages_), BuildPhone(), "phone");
  gtk_stack_add_named(GTK_STACK(pages_), BuildSettings(), "settings");
  gtk_stack_add_named(GTK_STACK(pages_),appearance_page_,"appearance");
  gtk_stack_add_named(GTK_STACK(pages_),news_page_,"news");
  adw_toolbar_view_set_content(ADW_TOOLBAR_VIEW(content), pages_);
  adw_overlay_split_view_set_content(ADW_OVERLAY_SPLIT_VIEW(split_), content);

  toasts_ = adw_toast_overlay_new();
  adw_toast_overlay_set_child(ADW_TOAST_OVERLAY(toasts_), split_);
  root_stack_ = gtk_stack_new();
  gtk_stack_add_named(GTK_STACK(root_stack_), toasts_, "main");

  GtkWidget* bin = adw_breakpoint_bin_new();
  gtk_widget_set_size_request(bin, 420, 480);
  adw_breakpoint_bin_set_child(ADW_BREAKPOINT_BIN(bin), root_stack_);
  auto* middle=adw_breakpoint_new(adw_breakpoint_condition_parse("max-width: 839sp"));
  adw_breakpoint_add_setters(middle,G_OBJECT(split_),"collapsed",TRUE,G_OBJECT(split_),"show-sidebar",FALSE,nullptr);
  adw_breakpoint_bin_add_breakpoint(ADW_BREAKPOINT_BIN(bin),middle);
  auto* narrow=adw_breakpoint_new(adw_breakpoint_condition_parse("max-width: 620sp"));
  adw_breakpoint_add_setters(narrow,G_OBJECT(split_),"collapsed",TRUE,G_OBJECT(split_),"show-sidebar",FALSE,
     G_OBJECT(modes_list_),"orientation",GTK_ORIENTATION_VERTICAL,G_OBJECT(performance_label_),"visible",FALSE,nullptr);
  adw_breakpoint_bin_add_breakpoint(ADW_BREAKPOINT_BIN(bin),narrow);

  adw_application_window_set_content(ADW_APPLICATION_WINDOW(window_), bin);

  const Page page = page_;
  page_ = Page::Audio;
  ShowPage(page);
  if (setup_step_ >= 0) ShowSetup(setup_step_);
  Render();
}

GtkWidget* SukutWindow::SidebarToggle(const char* name) {
  GtkWidget* toggle = gtk_toggle_button_new();
  gtk_button_set_icon_name(GTK_BUTTON(toggle), "sidebar-show-symbolic");
  gtk_widget_set_tooltip_text(toggle, name);
  Name(toggle, name);
  g_object_bind_property(split_, "show-sidebar", toggle, "active", static_cast<GBindingFlags>(G_BINDING_BIDIRECTIONAL | G_BINDING_SYNC_CREATE));
  return toggle;
}

GtkWidget* SukutWindow::BuildSidebar() {
  GtkWidget* view = adw_toolbar_view_new();
  GtkWidget* header = adw_header_bar_new();
  GtkWidget* title=adw_window_title_new(L("Sukut","سُكوت"),"");
  {

    GtkWidget* brand = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 8);
    sidebar_app_icon_ = gtk_image_new();
    gtk_image_set_pixel_size(GTK_IMAGE(sidebar_app_icon_), 31);
    gtk_box_append(GTK_BOX(brand), sidebar_app_icon_);
    gtk_box_append(GTK_BOX(brand), title);
    title = brand;
  }
  adw_header_bar_set_title_widget(ADW_HEADER_BAR(header),gtk_box_new(GTK_ORIENTATION_HORIZONTAL,0));
  adw_header_bar_pack_start(ADW_HEADER_BAR(header),title);
  auto* menu=gtk_menu_button_new();
  Name(menu,L("Main Menu","القائمة الرئيسية"));
  gtk_menu_button_set_icon_name(GTK_MENU_BUTTON(menu),"open-menu-symbolic");
  auto* pop=gtk_popover_new();
  auto* items=gtk_box_new(GTK_ORIENTATION_VERTICAL,4);
  auto* appearance=gtk_button_new_with_label(L("Appearance","المظهر"));
  auto* settings=gtk_button_new_with_label(L("Settings","الإعدادات"));
  auto* about=gtk_button_new_with_label(L("About Sukut","حول سُكوت"));
  for(auto* b:{appearance,settings,about}){
    gtk_widget_add_css_class(b,"flat");gtk_box_append(GTK_BOX(items),b);
    g_signal_connect_swapped(b,"clicked",G_CALLBACK(gtk_popover_popdown),pop);
  }
  Connect(appearance,"clicked",+[](GtkButton*,gpointer p){static_cast<SukutWindow*>(p)->ShowPage(Page::Appearance);},this);
  Connect(settings,"clicked",+[](GtkButton*,gpointer p){static_cast<SukutWindow*>(p)->ShowPage(Page::Settings);},this);
  Connect(about,"clicked",+[](GtkButton*,gpointer p){static_cast<SukutWindow*>(p)->ShowPage(Page::News);},this);
  gtk_popover_set_child(GTK_POPOVER(pop),items);
  gtk_menu_button_set_popover(GTK_MENU_BUTTON(menu),pop);
  adw_header_bar_pack_end(ADW_HEADER_BAR(header),menu);

  adw_toolbar_view_add_top_bar(ADW_TOOLBAR_VIEW(view), header);
  GtkWidget* box = gtk_box_new(GTK_ORIENTATION_VERTICAL, 0);
  auto row = [](const char* icon, const std::string& text) {
    GtkWidget* r = gtk_list_box_row_new();
    GtkWidget* content = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 12);
    gtk_box_append(GTK_BOX(content), Icon(icon));
    gtk_box_append(GTK_BOX(content), Label(text, nullptr, false));
    gtk_list_box_row_set_child(GTK_LIST_BOX_ROW(r), content);
    gtk_accessible_update_property(GTK_ACCESSIBLE(r), GTK_ACCESSIBLE_PROPERTY_LABEL, text.c_str(), -1);
    g_object_set_data_full(G_OBJECT(r), "sukut-name", g_strdup(text.c_str()), g_free);
    return r;
  };
  nav_top_ = gtk_list_box_new();
  gtk_widget_add_css_class(nav_top_, "navigation-sidebar");
  audio_row_ = row("io.github.altarafiya.Sukut-music-filter-symbolic", L("Audio", "الصوت"));
  gtk_list_box_append(GTK_LIST_BOX(nav_top_), audio_row_);
  files_row_ = row("folder-symbolic", L("Filter a file", "ترشيح ملف"));
  gtk_list_box_append(GTK_LIST_BOX(nav_top_), files_row_);
  phone_row_ = row("phone-symbolic", L("Phone", "الهاتف"));
  gtk_list_box_append(GTK_LIST_BOX(nav_top_), phone_row_);
  nav_bottom_ = gtk_list_box_new();
  gtk_widget_add_css_class(nav_bottom_, "navigation-sidebar");
  appearance_row_=row("applications-graphics-symbolic",L("Appearance","المظهر"));
  gtk_list_box_append(GTK_LIST_BOX(nav_top_),appearance_row_);
  news_row_=row("io.github.altarafiya.Sukut-spark-symbolic",L("What’s New","الجديد"));
  settings_row_=row("preferences-system-symbolic",L("Settings","الإعدادات"));
  help_row_=row("help-browser-symbolic",L("Help","المساعدة"));
  for(auto* r:{news_row_,settings_row_,help_row_})gtk_list_box_append(GTK_LIST_BOX(nav_bottom_),r);

  GtkWidget* spacer = gtk_box_new(GTK_ORIENTATION_VERTICAL, 0);
  gtk_widget_set_vexpand(spacer, TRUE);
  gtk_box_append(GTK_BOX(box), nav_top_);
  gtk_box_append(GTK_BOX(box), spacer);
  gtk_box_append(GTK_BOX(box), nav_bottom_);
  for (GtkWidget* list : {nav_top_, nav_bottom_})
    Connect(list, "row-activated", +[](GtkListBox*, GtkListBoxRow* r, gpointer self) {
      auto* s = static_cast<SukutWindow*>(self);
      auto* w=GTK_WIDGET(r);
      if(w==s->help_row_){s->ShowPage(s->page_);s->OpenHelp();}
      else s->ShowPage(w==s->settings_row_?Page::Settings:w==s->phone_row_?Page::Phone:w==s->files_row_?Page::Files:w==s->appearance_row_?Page::Appearance:w==s->news_row_?Page::News:Page::Audio);
      // A floating sidebar closes once a page is chosen; a docked one stays.
      if (adw_overlay_split_view_get_collapsed(ADW_OVERLAY_SPLIT_VIEW(s->split_)))
        adw_overlay_split_view_set_show_sidebar(ADW_OVERLAY_SPLIT_VIEW(s->split_), FALSE);
    }, this);
  adw_toolbar_view_set_content(ADW_TOOLBAR_VIEW(view), box);
  return view;
}

GtkWidget* SukutWindow::BuildAudio() {
  GtkWidget* scroll = gtk_scrolled_window_new();
  gtk_scrolled_window_set_policy(GTK_SCROLLED_WINDOW(scroll), GTK_POLICY_NEVER, GTK_POLICY_AUTOMATIC);
  GtkWidget* clamp = adw_clamp_new();
  adw_clamp_set_maximum_size(ADW_CLAMP(clamp),890);
  adw_clamp_set_tightening_threshold(ADW_CLAMP(clamp),890);
  audio_columns_ = gtk_box_new(GTK_ORIENTATION_VERTICAL, 23);
  for(auto edge : {gtk_widget_set_margin_start,gtk_widget_set_margin_end})edge(audio_columns_,22);
  gtk_widget_set_margin_top(audio_columns_,14);
  gtk_widget_set_margin_bottom(audio_columns_,20);
  auto* main=gtk_box_new(GTK_ORIENTATION_VERTICAL,24);
  auto* card=gtk_overlay_new();
  gtk_widget_add_css_class(card,"hero");
  gtk_widget_set_overflow(card,GTK_OVERFLOW_HIDDEN);
  wave_=gtk_drawing_area_new();
  wave_tick_=0;
  gtk_drawing_area_set_draw_func(GTK_DRAWING_AREA(wave_),+[](GtkDrawingArea*,cairo_t* c,int w,int h,gpointer data){
    static_cast<SukutWindow*>(data)->DrawWave(c,w,h);
  },this,nullptr);
  gtk_overlay_set_child(GTK_OVERLAY(card),wave_);
  power_button_=gtk_button_new();
  AddClasses(power_button_,{"flat","circle-power"});
  gtk_widget_set_halign(power_button_,GTK_ALIGN_CENTER);
  gtk_widget_set_valign(power_button_,GTK_ALIGN_CENTER);
  gtk_widget_set_size_request(power_button_,120,120);
  gtk_widget_set_margin_bottom(power_button_,32);
  gtk_overlay_add_overlay(GTK_OVERLAY(card),power_button_);
  status_title_=Label("","title-3",false);
  gtk_widget_set_halign(status_title_,GTK_ALIGN_CENTER);
  gtk_widget_set_valign(status_title_,GTK_ALIGN_END);
  gtk_widget_set_margin_bottom(status_title_,19);
  gtk_overlay_add_overlay(GTK_OVERLAY(card),status_title_);

  Connect(power_button_, "clicked", +[](GtkButton*, gpointer self) {
    auto* s = static_cast<SukutWindow*>(self);
    if (s->state_.mode == 0) s->RefreshSnapAccess();
    if (s->state_.mode == 0 && s->snap_audio_missing_) { s->OpenSnapAccessHelp(); return; }
    s->Select(s->state_.mode == 0 ? s->selected_mode_ : 0);
  }, this);
  gtk_box_append(GTK_BOX(main),card);
  GtkWidget* modes_card=gtk_box_new(GTK_ORIENTATION_VERTICAL,11);
  auto* heading=gtk_box_new(GTK_ORIENTATION_HORIZONTAL,5);
  gtk_box_append(GTK_BOX(heading),Label(L("Audio Mode","وضع الصوت"),"title-4"));
  auto* help=IconButton("help-about-symbolic",L("Audio modes","أوضاع الصوت"));
  AddClasses(help,{"flat","small-help"});
  Connect(help,"clicked",+[](GtkButton*,gpointer p){static_cast<SukutWindow*>(p)->OpenHelp();},this);
  gtk_box_append(GTK_BOX(heading),help);
  gtk_box_append(GTK_BOX(modes_card),heading);
  modes_list_=gtk_box_new(GTK_ORIENTATION_HORIZONTAL,12);
  gtk_box_set_homogeneous(GTK_BOX(modes_list_),TRUE);
  const char* subtitles[][2]={{"Remove music, keep speech","إزالة الموسيقى وإبقاء الكلام"},
    {"Adjust background sounds","اضبط أصوات الخلفية"},{"Isolate speech only","اعزل الكلام فقط"}};
  for(int m=1;m<=3;m++){
    auto* button=gtk_button_new();
    mode_checks_[m-1]=button;
    auto* body=gtk_box_new(GTK_ORIENTATION_VERTICAL,4);
    auto* glyph=Icon(kModeIcons[m],"mode-icon");
    gtk_widget_set_halign(glyph,GTK_ALIGN_START);
    gtk_widget_set_margin_bottom(glyph,7);
    const auto tone="mode-"+std::to_string(m);
    gtk_widget_add_css_class(glyph,tone.c_str());
    AddClasses(button,{"card","mix-choice",tone.c_str()});
    gtk_box_append(GTK_BOX(body),glyph);
    gtk_box_append(GTK_BOX(body),Label(ModeName(m),"heading"));
    auto* note=Label(L(subtitles[m-1][0],subtitles[m-1][1]),"dim-label");
    gtk_widget_add_css_class(note,"caption");
    gtk_box_append(GTK_BOX(body),note);
    gtk_button_set_child(GTK_BUTTON(button),body);
    Name(button,ModeName(m));gtk_widget_set_has_tooltip(button,FALSE);
    g_object_set_data(G_OBJECT(button),"mode",GINT_TO_POINTER(m));
    Connect(button,"clicked",+[](GtkButton* button,gpointer data){
      auto* s=static_cast<SukutWindow*>(data);
      int id=GPOINTER_TO_INT(g_object_get_data(G_OBJECT(button),"mode"));
      auto now=g_get_monotonic_time();
      if(id!=2||now-s->last_click_>850000)s->clicks_=0;
      s->last_click_=now;
      if(id==2&&++s->clicks_==5){
        s->clicks_=0;
        if(s->state_.advanced_optimized)s->SetAdvancedMix(false);
        else s->OpenAdvancedMix();
      } else if(id!=s->selected_mode_)s->ChooseMode(id);
    },this);
    gtk_box_append(GTK_BOX(modes_list_),button);
  }
  gtk_box_append(GTK_BOX(modes_card),modes_list_);

  background_card_ = gtk_box_new(GTK_ORIENTATION_VERTICAL, 6);
  gtk_widget_set_margin_top(background_card_, 8);
  GtkWidget* bg_header = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 8);
  GtkWidget* bg_title = Label(L("Background level", "مستوى الخلفية"), "section-heading", false);
  gtk_widget_set_hexpand(bg_title, TRUE);
  background_value_ = Label("", "accent-text", false);
  gtk_widget_add_css_class(background_value_, "heading");
  gtk_widget_set_direction(background_value_, GTK_TEXT_DIR_LTR);
  gtk_box_append(GTK_BOX(bg_header), bg_title);
  gtk_box_append(GTK_BOX(bg_header), background_value_);
  background_scale_ = CommitScale(-20, 10, &applying_,
      [this](int db) { gtk_label_set_text(GTK_LABEL(background_value_), Gain(db).c_str()); },
      [this](int db) { CommitBackground(db); });
  Name(background_scale_, L("Background level", "مستوى الخلفية"));
  gtk_widget_set_has_tooltip(background_scale_, FALSE);
  gtk_box_append(GTK_BOX(background_card_), bg_header);
  gtk_box_append(GTK_BOX(background_card_), background_scale_);
  gtk_box_append(GTK_BOX(modes_card), background_card_);
  advanced_mix_card_ = gtk_box_new(GTK_ORIENTATION_VERTICAL, 6);
  gtk_widget_set_margin_top(advanced_mix_card_, 8);
  advanced_mix_values_={}; advanced_mix_scales_={};
  gtk_box_append(GTK_BOX(modes_card),advanced_mix_card_);
  gtk_box_append(GTK_BOX(main), modes_card);

  AddClasses(background_card_,{"card","mix-pad","mode-2"});
  gtk_box_prepend(GTK_BOX(bg_header),Icon("audio-speakers-symbolic"));
  AddClasses(advanced_mix_card_,{"card","mix-pad"});
  gtk_box_append(GTK_BOX(audio_columns_),main);

  gtk_box_append(GTK_BOX(audio_columns_), BuildPlayback());
  adw_clamp_set_child(ADW_CLAMP(clamp), audio_columns_);
  gtk_scrolled_window_set_child(GTK_SCROLLED_WINDOW(scroll), clamp);
  return scroll;
}

GtkWidget* SukutWindow::BuildOutputList(GtkWidget** list_out) {
  *list_out = BoxedList();
  gtk_accessible_update_property(GTK_ACCESSIBLE(*list_out), GTK_ACCESSIBLE_PROPERTY_LABEL, L("Audio output", "مخرج الصوت"), -1);
  return *list_out;
}

GtkWidget* SukutWindow::BuildBuffering(GtkWidget** group_out) {
  GtkWidget* box = gtk_box_new(GTK_ORIENTATION_VERTICAL, 8);
  GtkWidget* group = adw_toggle_group_new();
  adw_toggle_group_set_homogeneous(ADW_TOGGLE_GROUP(group), TRUE);
  gtk_accessible_update_property(GTK_ACCESSIBLE(group), GTK_ACCESSIBLE_PROPERTY_LABEL, L("Audio buffering", "التخزين المؤقت للصوت"), -1);
  const char* names[5][2] = {{"Lowest", "الأقل"}, {"Balanced", "متوازن"}, {"Maximum", "الأكبر"},{"Smart","ذكي"},{"High","مرتفع"}};
  for (int level : {3,0,1,4,2}) {
    AdwToggle* toggle = adw_toggle_new();
    adw_toggle_set_name(toggle, std::to_string(level).c_str());
    GtkWidget* content = gtk_box_new(GTK_ORIENTATION_VERTICAL, 4);
    gtk_widget_set_halign(content, GTK_ALIGN_CENTER);
    const std::string tone = "mode-" + std::to_string(level + 1);
    GtkWidget* icon = Icon(kBufferIcons[level], tone.c_str());
    gtk_box_append(GTK_BOX(content), icon);
    GtkWidget* label = gtk_label_new(L(names[level][0], names[level][1]));
    gtk_widget_add_css_class(label, tone.c_str());
    gtk_box_append(GTK_BOX(content), label);
    gtk_widget_add_css_class(content, "buffer-choice");
    adw_toggle_set_child(toggle, content);
    adw_toggle_set_tooltip(toggle, L(names[level][0], names[level][1]));
    adw_toggle_group_add(ADW_TOGGLE_GROUP(group), toggle);
  }
  Connect(group, "notify::active-name", +[](GObject* g, GParamSpec*, gpointer self) {
    auto* s = static_cast<SukutWindow*>(self);
    const char* name = adw_toggle_group_get_active_name(ADW_TOGGLE_GROUP(g));
    if (!s->applying_ && name) s->ChooseBuffering(std::atoi(name));
  }, this);
  gtk_box_append(GTK_BOX(box), group);
  GtkWidget* tip = Label(L("Higher buffering reduces interruptions and adds audio delay.", "زيادة التخزين المؤقت تقلّل التقطّع وتزيد تأخير الصوت."),
                         "dim-label");
  gtk_widget_add_css_class(tip, "caption");
  gtk_box_append(GTK_BOX(box), tip);
  *group_out = group;
  return box;
}

GtkWidget* SukutWindow::BuildPlayback() {
  auto* card=gtk_box_new(GTK_ORIENTATION_VERTICAL,10);
  refresh_button_=IconButton("view-refresh-symbolic",L("Refresh devices and apps","تحديث الأجهزة والتطبيقات"));
  gtk_widget_add_css_class(refresh_button_,"flat");
  Connect(refresh_button_,"clicked",+[](GtkButton*,gpointer p){static_cast<SukutWindow*>(p)->RefreshCatalog();},this);
  auto* title=gtk_box_new(GTK_ORIENTATION_HORIZONTAL,6);
  auto* label=Label(L("Playback","التشغيل"),"title-4");
  gtk_widget_set_hexpand(label,TRUE);
  gtk_box_append(GTK_BOX(title),label);
  gtk_box_append(GTK_BOX(title),refresh_button_);
  gtk_box_append(GTK_BOX(card),title);
  auto* routes=BoxedList();
  gtk_box_append(GTK_BOX(card),routes);
  apps_list_=BoxedList();
  BuildOutputList(&outputs_list_);
  for (bool output : {false,true}) {
    auto* r=adw_expander_row_new();
    auto* value=gtk_label_new("");
    gtk_label_set_ellipsize(GTK_LABEL(value),PANGO_ELLIPSIZE_END);
    gtk_label_set_max_width_chars(GTK_LABEL(value),24);
    gtk_widget_add_css_class(value,"dim-label");
    (output?device_value_:source_value_)=value;
    adw_preferences_row_set_title(ADW_PREFERENCES_ROW(r),output?L("Output Device","جهاز الإخراج"):L("Audio Source","مصدر الصوت"));
    adw_expander_row_add_prefix(ADW_EXPANDER_ROW(r),Icon(output?"audio-speakers-symbolic":"computer-symbolic"));
    adw_expander_row_add_suffix(ADW_EXPANDER_ROW(r),value);
    adw_expander_row_add_row(ADW_EXPANDER_ROW(r),output?outputs_list_:apps_list_);
    Connect(r,"notify::expanded",+[](GObject* r,GParamSpec*,gpointer p){
      if(adw_expander_row_get_expanded(ADW_EXPANDER_ROW(r)))static_cast<SukutWindow*>(p)->RefreshCatalog();
    },this);
    gtk_list_box_append(GTK_LIST_BOX(routes),r);
  }
  easyeffects_button_=gtk_button_new_with_label(L("Using EasyEffects","استخدام EasyEffects"));
  AddClasses(easyeffects_button_,{"flat","caption"});
  Connect(easyeffects_button_,"clicked",+[](GtkButton*,gpointer p){static_cast<SukutWindow*>(p)->OpenEasyEffectsHelp();},this);
  gtk_box_append(GTK_BOX(card),easyeffects_button_);
  return card;
}

void SukutWindow::OpenPerformance() {
  struct Draft {
    SukutWindow* owner;
    AdwDialog* dialog;
    GtkWidget *smart,*buffer,*cpu,*reveal,*summary;
  };
  auto* dialog=adw_dialog_new();
  adw_dialog_set_title(dialog,L("Engine Performance","أداء المحرّك"));
  adw_dialog_set_content_width(dialog,482);
  auto* view=adw_toolbar_view_new();
  adw_toolbar_view_add_top_bar(ADW_TOOLBAR_VIEW(view),adw_header_bar_new());
  auto* body=gtk_box_new(GTK_ORIENTATION_VERTICAL,16);
  AddClasses(body,{"engine-pad"});
  auto* smart=adw_switch_row_new();
  adw_preferences_row_set_title(ADW_PREFERENCES_ROW(smart),L("Smart Mode","الوضع الذكي"));
  gtk_widget_add_css_class(smart,"smart-text");
  adw_action_row_add_prefix(ADW_ACTION_ROW(smart),Icon("io.github.altarafiya.Sukut-brain-symbolic","mode-1"));
  auto* top=BoxedList();
  gtk_list_box_append(GTK_LIST_BOX(top),smart);
  gtk_box_append(GTK_BOX(body),top);
  auto* summary=Label(L("Sukut adjusts buffering and CPU saving to match your computer’s speed and workload.","يضبط سُكوت التخزين المؤقت وتوفير المعالج تلقائيًا حسب سرعة جهازك والحمل عليه."),"dim-label");
  gtk_box_append(GTK_BOX(body),summary);
  auto* reveal=gtk_revealer_new();
  gtk_revealer_set_transition_duration(GTK_REVEALER(reveal),state_.animations?230:0);
  auto* details=gtk_box_new(GTK_ORIENTATION_VERTICAL,12);
  auto choices=[&](bool cpu) {
    const char* bufferNames[]={L("Lowest","الأقل"),L("Balanced","متوازن"),L("High","مرتفع"),L("Maximum","الأقصى")};
    const char* cpuNames[]={L("Off","إيقاف"),L("Light","خفيف"),L("Moderate","متوسط"),L("Maximum","الأقصى")};
    const char* icons[]={"system-shutdown-symbolic","power-profile-power-saver-symbolic","applications-engineering-symbolic","power-profile-performance-symbolic"};
    const int ids[]={0,1,4,2};
    auto* group=adw_toggle_group_new();
    adw_toggle_group_set_homogeneous(ADW_TOGGLE_GROUP(group),TRUE);
    for(int i=0;i<4;i++){
      auto* choice=adw_toggle_new();
      auto* tile=gtk_box_new(GTK_ORIENTATION_VERTICAL,6);
      const char* label=cpu?cpuNames[i]:bufferNames[i];
      adw_toggle_set_name(choice,std::to_string(cpu?i:ids[i]).c_str());
      adw_toggle_set_tooltip(choice,label);
      gtk_box_append(GTK_BOX(tile),Icon(cpu?icons[i]:kBufferIcons[ids[i]],"mode-1"));
      gtk_box_append(GTK_BOX(tile),gtk_label_new(label));
      gtk_widget_add_css_class(tile,"engine-choice");
      adw_toggle_set_child(choice,tile);
      adw_toggle_group_add(ADW_TOGGLE_GROUP(group),choice);
    }
    gtk_box_append(GTK_BOX(details),Label(cpu?L("CPU Saving","توفير المعالج"):L("Audio Buffering","التخزين المؤقت للصوت"),"heading"));
    gtk_box_append(GTK_BOX(details),group);
    return group;
  };
  auto* buffer=choices(false);
  auto* cpu=choices(true);
  adw_toggle_group_set_active_name(ADW_TOGGLE_GROUP(buffer),std::to_string(state_.buffering==3?state_.manual_buffering:state_.buffering).c_str());
  adw_toggle_group_set_active(ADW_TOGGLE_GROUP(cpu),state_.cpu_saving);
  gtk_revealer_set_child(GTK_REVEALER(reveal),details);
  gtk_box_append(GTK_BOX(body),reveal);
  auto* draft=new Draft{this,dialog,smart,buffer,cpu,reveal,summary};
  g_object_set_data_full(G_OBJECT(dialog),"draft",draft,+[](gpointer d){delete static_cast<Draft*>(d);});
  auto update=+[](GObject*,GParamSpec*,gpointer data){
    auto* d=static_cast<Draft*>(data);
    bool automatic=adw_switch_row_get_active(ADW_SWITCH_ROW(d->smart));
    gtk_widget_set_visible(d->summary,automatic);
    gtk_revealer_set_reveal_child(GTK_REVEALER(d->reveal),!automatic);
  };
  adw_switch_row_set_active(ADW_SWITCH_ROW(smart),state_.buffering==3);
  update(nullptr,nullptr,draft);
  Connect(smart,"notify::active",update,draft);
  auto* actions=gtk_box_new(GTK_ORIENTATION_HORIZONTAL,12);
  gtk_box_set_homogeneous(GTK_BOX(actions),TRUE);
  auto* cancel=gtk_button_new_with_label(L("Cancel","إلغاء"));
  auto* apply=gtk_button_new_with_label(L("Apply","تطبيق"));
  AddClasses(apply,{"suggested-action","pill"});
  gtk_widget_add_css_class(cancel,"pill");
  gtk_box_append(GTK_BOX(actions),cancel);gtk_box_append(GTK_BOX(actions),apply);
  Connect(cancel,"clicked",+[](GtkButton*,gpointer d){adw_dialog_close(ADW_DIALOG(d));},dialog);
  Connect(apply,"clicked",+[](GtkButton*,gpointer data){
    auto* d=static_cast<Draft*>(data);auto* s=d->owner;
    int manual=std::atoi(adw_toggle_group_get_active_name(ADW_TOGGLE_GROUP(d->buffer)));
    int level=adw_switch_row_get_active(ADW_SWITCH_ROW(d->smart))?3:manual;
    int saving=adw_toggle_group_get_active(ADW_TOGGLE_GROUP(d->cpu));
    if(level!=s->state_.buffering||saving!=s->state_.cpu_saving||manual!=s->state_.manual_buffering){
      s->Send({"performance",std::to_string(level),std::to_string(saving),std::to_string(manual)},
        [s](bool ok,const std::string& err){if(!ok)s->Toast(err);s->Poll();});
    }
    adw_dialog_close(d->dialog);
  },draft);
  gtk_box_append(GTK_BOX(body),actions);
  auto* scroll=gtk_scrolled_window_new();
  gtk_scrolled_window_set_policy(GTK_SCROLLED_WINDOW(scroll),GTK_POLICY_NEVER,GTK_POLICY_AUTOMATIC);
  gtk_scrolled_window_set_propagate_natural_height(GTK_SCROLLED_WINDOW(scroll),TRUE);
  gtk_scrolled_window_set_child(GTK_SCROLLED_WINDOW(scroll),body);
  adw_toolbar_view_set_content(ADW_TOOLBAR_VIEW(view),scroll);
  adw_dialog_set_child(dialog,view);
  adw_dialog_present(dialog,window_);
}

// Render at most 30 fps. No timers or inference are needed for a stationary control.
void SukutWindow::UpdateWave() {
  const bool running=command_ || state_.busy || state_.reconnecting || state_.mode!=0;
  gboolean enabled=TRUE;
  g_object_get(gtk_widget_get_settings(wave_), "gtk-enable-animations", &enabled, nullptr);
  const bool animate=running && enabled && state_.animations && !adw_style_manager_get_high_contrast(adw_style_manager_get_default());
  if (animate && !wave_tick_) {
    wave_tick_=gtk_widget_add_tick_callback(wave_,+[](GtkWidget* w,GdkFrameClock* clock,gpointer data)->gboolean{
      auto* s=static_cast<SukutWindow*>(data);
      const auto now=gdk_frame_clock_get_frame_time(clock);
      if(now-s->wave_time_>=33000) {s->wave_time_=now;gtk_widget_queue_draw(w);}
      return G_SOURCE_CONTINUE;
    },this,nullptr);
  } else if(!animate && wave_tick_) {
    gtk_widget_remove_tick_callback(wave_,wave_tick_);wave_tick_=0;
  }
  gtk_widget_queue_draw(wave_);
}

void SukutWindow::DrawWave(cairo_t* c,int w,int h) {
  auto* style=adw_style_manager_get_default();
  bool dark=adw_style_manager_get_dark(style),hc=adw_style_manager_get_high_contrast(style);
  const int m=std::clamp(selected_mode_,1,3)-1;
  const bool starting=command_||state_.busy||state_.reconnecting;
  const bool active=state_.mode!=0||starting;
  const double pi=3.14159265, x=w*.5,y=h*.43,r=h*.27;
  auto ink=[&](int color,double alpha=1.0){
    cairo_set_source_rgba(c,((color>>16)&255)/255.,((color>>8)&255)/255.,(color&255)/255.,alpha);
  };
  int tones[]={dark?0x81bdff:0x1464ba,dark?0x63dfb4:0x0b8062,dark?0xc9a2ff:0x8446bf};
  int bands[][3]={{0x40cfff,0x4b89fc,0x89b8ff},{0x26d7ea,0x50dbaa,0x219bcd},{0xb081ff,0x986bff,0xe08afe}};
  int tone=hc?(dark?0xffffff:0x000000):tones[m];
  int base=dark?0x171f29:0xeef7ff;
  ink(base);cairo_paint(c);
  ink(tone,.065);cairo_paint(c);
  if(!hc) {
    ink(tone,.18);
    for(int a=w/2%22;a<w;a+=22)for(int b=h/2%22;b<h;b+=22)cairo_rectangle(c,a,b,1.3,1.3);
    cairo_fill(c);
  }
  double phase=wave_tick_?wave_time_/1370000.:0;
  double t=wave_tick_?.21:1.;
  density_+=((m==2?1.5:m==1?1.12:1.)-density_)*t;
  const double heights[][3]={{1,.83,.68},{.77,.40,.58},{.42,.31,.36}};
  for(int j=0;j<3;j++){
    double target=heights[m][j];
    auto* scale=state_.advanced_optimized?advanced_mix_scales_[j]:(j==2?background_scale_:nullptr);
    if(m==1 && scale) {
      double v=gtk_range_get_value(GTK_RANGE(scale)); target=v<-20?0:.09+(v+21)/26.;
    }
    wave_level_[j]+=(target-wave_level_[j])*t;
    if(!active)continue;
    for(int line=0;line<(hc?1:10);line++){
      double v=line/10.;
      ink(dark?bands[m][j]:tone,line==0?.94:.135-.08*v);
      cairo_set_line_width(c,line==0?1.55:.82);
      for(int a=0;a<=w+3;a+=3){
        double u=double(a)/w;
        double env=.055+.945*std::pow(std::max(0.,std::sin(pi*u)),1.22);
        double angle=(u-.5)*density_*(18+j*2.7)+phase*(.75+j*.24)+j*2.08+v*(1.15+.2*j);
        double b=y+h*.34*env*wave_level_[j]*(1-v*.57)*(.83*std::sin(angle)+.17*std::cos(angle*.52+phase*.28+j));
        cairo_line_to(c,a,b);
      }
      cairo_stroke(c);
    }
  }
  if(!active){ink(tone,.48);cairo_set_line_width(c,1.3);cairo_move_to(c,0,y);cairo_line_to(c,w,y);cairo_stroke(c);}
  auto disc=[&](double radius,int color,double opacity){ink(color,opacity);cairo_arc(c,x,y,radius,0,2*pi);cairo_fill(c);};
  disc(r+14,tone,.09);disc(r+7,tone,.22);disc(r,tone,1);
  cairo_set_line_cap(c,CAIRO_LINE_CAP_ROUND);
  if(active){
    ink(dark?0x092139:0xffffff);cairo_set_line_width(c,.13*r);
    const double bars[][5]={{.16,.31,.46,.31,.16},{.25,.43,.24,.36,.18},{.12,.22,.34,.22,.12}};
    for(int a=0;a<5;a++){
      double half=r*(starting?.28+.17*std::sin(phase*10+a*1.45):bars[m][a]);
      cairo_move_to(c,x+(a-2)*r*.21,y-half+.05*r);cairo_rel_line_to(c,0,2*half-.1*r);
    }
    cairo_stroke(c);
  }else{
    disc(r-2,base,1);ink(tone);cairo_set_line_width(c,.063*r);
    cairo_arc(c,x,y+.025*r,.31*r,-.29*pi,1.29*pi);cairo_move_to(c,x,y-.36*r);cairo_line_to(c,x,y);cairo_stroke(c);
  }
}

GtkWidget* SukutWindow::BuildSettings() {
  settings_page_=adw_preferences_page_new();
  appearance_page_=adw_preferences_page_new();
  news_page_=adw_preferences_page_new();
  GtkWidget* target=appearance_page_;
  auto group=[&target](const std::string& title){

    GtkWidget* g = adw_preferences_group_new();
    adw_preferences_group_set_title(ADW_PREFERENCES_GROUP(g), title.c_str());
    adw_preferences_page_add(ADW_PREFERENCES_PAGE(target), ADW_PREFERENCES_GROUP(g));
    return g;
  };
  auto icon = [](GtkWidget* row, const char* name) { adw_action_row_add_prefix(ADW_ACTION_ROW(row), Icon(name)); };

  // General.
  GtkWidget* general = group(L("General", "عام"));
  language_row_ = adw_combo_row_new();
  adw_preferences_row_set_title(ADW_PREFERENCES_ROW(language_row_), L("Language", "اللغة"));
  const char* languages[] = {"English", "العربية", nullptr};
  adw_combo_row_set_model(ADW_COMBO_ROW(language_row_), G_LIST_MODEL(gtk_string_list_new(languages)));
  icon(language_row_, "preferences-desktop-locale-symbolic");
  Connect(language_row_, "notify::selected", +[](GObject* row, GParamSpec*, gpointer self) {
    auto* s = static_cast<SukutWindow*>(self);
    if (!s->applying_) s->SetLanguage(adw_combo_row_get_selected(ADW_COMBO_ROW(row)) == 1);
  }, this);
  adw_preferences_group_add(ADW_PREFERENCES_GROUP(general), language_row_);
  theme_row_ = adw_combo_row_new();
  adw_preferences_row_set_title(ADW_PREFERENCES_ROW(theme_row_), L("App theme", "المظهر"));
  const char* themes[] = {L("System", "النظام"), L("Light", "فاتح"), L("Dark", "داكن"), nullptr};
  adw_combo_row_set_model(ADW_COMBO_ROW(theme_row_), G_LIST_MODEL(gtk_string_list_new(themes)));
  icon(theme_row_, "preferences-desktop-appearance-symbolic");
  Connect(theme_row_, "notify::selected", +[](GObject* row, GParamSpec*, gpointer self) {
    auto* s = static_cast<SukutWindow*>(self);
    const guint selected = adw_combo_row_get_selected(ADW_COMBO_ROW(row));
    if (!s->applying_) s->SetTheme(selected == 1 ? "light" : selected == 2 ? "dark" : "system");
  }, this);
  adw_preferences_group_add(ADW_PREFERENCES_GROUP(general), theme_row_);
  auto option=[this](GtkWidget* group,const char* key,const char* title){
    auto* r=adw_switch_row_new();
    adw_preferences_row_set_title(ADW_PREFERENCES_ROW(r),title);
    g_object_set_data(G_OBJECT(r),"setting-key",const_cast<char*>(key));
    Connect(r,"notify::active",+[](GObject* o,GParamSpec*,gpointer data){
      auto* s=static_cast<SukutWindow*>(data);
      if(!s->applying_)s->Save(static_cast<const char*>(g_object_get_data(o,"setting-key")),adw_switch_row_get_active(ADW_SWITCH_ROW(o))?"1":"0");
    },this);
    adw_preferences_group_add(ADW_PREFERENCES_GROUP(group),r);return r;
  };
  tint_row_=option(general,"Tint",L("Tint Background","تلوين الخلفية"));
  target=settings_page_;
  general=group(L("Window","النافذة"));
  compact_row_=option(general,"Compact",L("Compact Layout","واجهة مدمجة"));
  animations_row_=option(general,"Animations",L("Animations","الحركة"));
  tray_row_=adw_switch_row_new();
  adw_preferences_row_set_title(ADW_PREFERENCES_ROW(tray_row_), L("Close to tray", "الإغلاق إلى منطقة الإشعارات"));
  icon(tray_row_, "go-down-symbolic");
  Connect(tray_row_, "notify::active", +[](GObject* row, GParamSpec*, gpointer self) {
    auto* s = static_cast<SukutWindow*>(self);
    if (s->applying_) return;
    s->state_.close_to_tray = adw_switch_row_get_active(ADW_SWITCH_ROW(row));
    s->Save("CloseToTray", s->state_.close_to_tray ? "1" : "0");
  }, this);
  adw_preferences_group_add(ADW_PREFERENCES_GROUP(general), tray_row_);
  autostart_row_ = adw_switch_row_new();
  adw_preferences_row_set_title(ADW_PREFERENCES_ROW(autostart_row_), L("Start with system", "التشغيل مع النظام"));
  adw_action_row_set_subtitle(ADW_ACTION_ROW(autostart_row_),
                              L("Start Sukut in the tray when you sign in.", "يبدأ سُكوت في منطقة الإشعارات عند تسجيل الدخول."));
  icon(autostart_row_, "system-run-symbolic");
  Connect(autostart_row_, "notify::active", +[](GObject* row, GParamSpec*, gpointer self) {
    auto* s = static_cast<SukutWindow*>(self);
    if (s->applying_) return;
    const bool on = adw_switch_row_get_active(ADW_SWITCH_ROW(row));
    s->Send({"settings", std::string("StartWithSystem=") + (on ? "1" : "0")}, [s, on](bool ok, const std::string& error) {
      if (ok) { s->state_.start_with_system = on; return; }
      s->Toast(error);
      s->Render();
    });
  }, this);
  adw_preferences_group_add(ADW_PREFERENCES_GROUP(general), autostart_row_);
  gtk_widget_set_visible(autostart_row_, !InSandbox());  // writes to the autostart folder, outside the sandbox

  const char* desktop = g_getenv("XDG_CURRENT_DESKTOP");
  if (desktop != nullptr && (g_strrstr(desktop, "KDE") || g_strrstr(desktop, "Plasma"))) {
    GtkWidget* kde = group(L("KDE Plasma 6 widget", "ودجة كيدي بلازما ٦"));
    adw_preferences_group_set_description(ADW_PREFERENCES_GROUP(kde),
        L("Right-click the desktop or panel, enter Edit Mode, then choose Add Widgets. For Snap or Flatpak, "
          "save the widget below and choose Get New Widgets → Install Widget From Local File. Add Sukut Toggle and use its Appearance settings to pick a desktop layout.",
          "انقر بزر الفأرة الأيمن على سطح المكتب أو اللوحة، وادخل وضع التحرير، ثم اختر إضافة ودجات. "
          "في Snap أو Flatpak، احفظ الودجة أدناه واختر الحصول على ودجات جديدة ← التثبيت من ملف محلي. أضف مفتاح سُكوت واختر تخطيط سطح المكتب من إعدادات المظهر."));
    GtkWidget* save = adw_action_row_new();
    adw_preferences_row_set_title(ADW_PREFERENCES_ROW(save), L("Save Sukut Toggle widget", "حفظ ودجة مفتاح سُكوت"));
    icon(save, "document-save-symbolic");
    adw_action_row_add_suffix(ADW_ACTION_ROW(save), Icon("go-next-symbolic"));
    gtk_list_box_row_set_activatable(GTK_LIST_BOX_ROW(save), TRUE);
    Connect(save, "activated", +[](AdwActionRow* row, gpointer self) {
      auto* s = static_cast<SukutWindow*>(self);
      auto* dialog = gtk_file_dialog_new();
      gtk_file_dialog_set_initial_name(dialog, "SukutToggle.plasmoid");
      GtkRoot* root = gtk_widget_get_root(GTK_WIDGET(row));
      gtk_file_dialog_save(dialog, GTK_WINDOW(root), nullptr, +[](GObject* dialog, GAsyncResult* result, gpointer data) {
        auto* window = GTK_WIDGET(data);
        GError* error = nullptr;
        GFile* destination = gtk_file_dialog_save_finish(GTK_FILE_DIALOG(dialog), result, &error);
        if (destination != nullptr) {
          GFile* source = g_file_new_for_path((DataDir() / "kde/SukutToggle.plasmoid").c_str());
          g_file_copy(source, destination, G_FILE_COPY_OVERWRITE, nullptr, nullptr, nullptr, &error);
          g_object_unref(source);
          g_object_unref(destination);
        }
        if (error != nullptr && !g_error_matches(error, GTK_DIALOG_ERROR, GTK_DIALOG_ERROR_DISMISSED)) {
          auto* overlay = ADW_TOAST_OVERLAY(window);
          adw_toast_overlay_add_toast(overlay, adw_toast_new(error->message));
        }
        g_clear_error(&error);
        g_object_unref(window);
      }, g_object_ref(s->toasts_));
      g_object_unref(dialog);
    }, this);
    adw_preferences_group_add(ADW_PREFERENCES_GROUP(kde), save);
  }

  // App icon: five marks on a rounded square of the chosen colour (window/AppIcon.h).
  target=appearance_page_;
  GtkWidget* appearance = group(L("App icon", "أيقونة التطبيق"));
  adw_preferences_group_set_description(ADW_PREFERENCES_GROUP(appearance),
      InSandbox() ? L("Used inside Sukut. Your desktop launcher uses the package icon. Save your choice to use it in a custom launcher.",
                      "تظهر داخل سُكوت. يستخدم مُشغّل سطح المكتب أيقونة الحزمة. احفظ اختيارك لاستخدامه في مُشغّل مخصص.")
                  : L("Used in the menu, the taskbar and this window. The tray keeps the س icon.",
                      "تظهر في القائمة وشريط المهام وهذه النافذة. تبقى أيقونة س في منطقة الإشعارات."));
  {
    GtkWidget* row = adw_preferences_row_new();
    gtk_list_box_row_set_activatable(GTK_LIST_BOX_ROW(row), FALSE);
    gtk_widget_set_focusable(row, FALSE);  // the choices inside take focus
    GtkWidget* box = gtk_box_new(GTK_ORIENTATION_VERTICAL, 12);
    for (auto edge : {gtk_widget_set_margin_top, gtk_widget_set_margin_bottom, gtk_widget_set_margin_start, gtk_widget_set_margin_end}) edge(box, 12);
    icon_marks_ = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 8);
    gtk_box_set_homogeneous(GTK_BOX(icon_marks_), TRUE);
    icon_colors_ = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 6);
    gtk_box_append(GTK_BOX(box), icon_marks_);
    gtk_box_append(GTK_BOX(box), Label(L("Background colour", "لون الخلفية"), "dim-label"));
    gtk_box_append(GTK_BOX(box), icon_colors_);
    gtk_list_box_row_set_child(GTK_LIST_BOX_ROW(row), box);
    adw_preferences_group_add(ADW_PREFERENCES_GROUP(appearance), row);
  }
  if (InSandbox()) {
    GtkWidget* save = adw_action_row_new();
    adw_preferences_row_set_title(ADW_PREFERENCES_ROW(save), L("Save app icon", "حفظ أيقونة التطبيق"));
    icon(save, "document-save-symbolic");
    adw_action_row_add_suffix(ADW_ACTION_ROW(save), Icon("go-next-symbolic"));
    gtk_list_box_row_set_activatable(GTK_LIST_BOX_ROW(save), TRUE);
    Connect(save, "activated", +[](AdwActionRow*, gpointer self) { static_cast<SukutWindow*>(self)->ExportAppIcon(); }, this);
    adw_preferences_group_add(ADW_PREFERENCES_GROUP(appearance), save);
  }

  // Audio: amplification.
  target=settings_page_;
  GtkWidget* audio = group(L("Audio", "الصوت"));
  GtkWidget* amp_row = adw_preferences_row_new();
  adw_preferences_row_set_title(ADW_PREFERENCES_ROW(amp_row), L("Audio amplification", "تضخيم الصوت"));
  gtk_list_box_row_set_activatable(GTK_LIST_BOX_ROW(amp_row), FALSE);
  GtkWidget* amp = gtk_box_new(GTK_ORIENTATION_VERTICAL, 6);
  for (auto edge : {gtk_widget_set_margin_top, gtk_widget_set_margin_bottom}) edge(amp, 10);
  for (auto edge : {gtk_widget_set_margin_start, gtk_widget_set_margin_end}) edge(amp, 12);
  GtkWidget* amp_header = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 12);
  gtk_box_append(GTK_BOX(amp_header), Icon("audio-volume-high-symbolic", "mode-2"));
  GtkWidget* amp_title = Label(L("Audio amplification", "تضخيم الصوت"), "section-heading", false);
  gtk_widget_set_hexpand(amp_title, TRUE);
  gtk_box_append(GTK_BOX(amp_header), amp_title);
  amp_value_ = Label("", "mode-2", false);
  gtk_widget_add_css_class(amp_value_, "heading");
  gtk_widget_set_direction(amp_value_, GTK_TEXT_DIR_LTR);
  gtk_box_append(GTK_BOX(amp_header), amp_value_);
  gtk_box_append(GTK_BOX(amp), amp_header);
  amp_scale_ = CommitScale(0, 20, &applying_, [this](int db) { gtk_label_set_text(GTK_LABEL(amp_value_), Gain(db).c_str()); },
                           [this](int db) { CommitAmplification(db); });

  Name(amp_scale_, L("Audio amplification", "تضخيم الصوت"));
  gtk_widget_set_has_tooltip(amp_scale_, FALSE);
  gtk_box_append(GTK_BOX(amp), amp_scale_);
  GtkWidget* note = Label(L("Processing modes only. Peak protection limits boost on loud audio.",
                            "يعمل مع أوضاع المعالجة فقط. تحدّ الحماية من القمم من التضخيم عندما يكون الصوت مرتفعًا."), "dim-label");
  gtk_widget_add_css_class(note, "caption");
  gtk_box_append(GTK_BOX(amp), note);
  gtk_list_box_row_set_child(GTK_LIST_BOX_ROW(amp_row), amp);
  adw_preferences_group_add(ADW_PREFERENCES_GROUP(audio), amp_row);

  // Shortcuts.
  GtkWidget* shortcuts = group(L("Shortcuts", "اختصارات"));
  GtkWidget* sound = adw_action_row_new();
  adw_preferences_row_set_title(ADW_PREFERENCES_ROW(sound), L("Sound settings", "إعدادات الصوت"));
  adw_action_row_set_subtitle(ADW_ACTION_ROW(sound), L("The system's own volume and devices", "مستوى الصوت والأجهزة في النظام"));
  icon(sound, "multimedia-volume-control-symbolic");
  adw_action_row_add_suffix(ADW_ACTION_ROW(sound), Icon(Ar() ? "go-previous-symbolic" : "go-next-symbolic"));
  gtk_list_box_row_set_activatable(GTK_LIST_BOX_ROW(sound), TRUE);
  Connect(sound, "activated", +[](AdwActionRow*, gpointer self) { static_cast<SukutWindow*>(self)->OpenSoundSettings(); }, this);
  adw_preferences_group_add(ADW_PREFERENCES_GROUP(shortcuts), sound);
  gtk_widget_set_visible(sound, !InSandbox());  // the desktop's settings app can't be started from the sandbox
  GtkWidget* setup = adw_action_row_new();
  adw_preferences_row_set_title(ADW_PREFERENCES_ROW(setup), L("Setup guide", "دليل الإعداد"));
  icon(setup, "help-browser-symbolic");
  GtkWidget* open_guide = gtk_button_new_with_label(L("Open guide", "فتح الدليل"));
  gtk_widget_set_valign(open_guide, GTK_ALIGN_CENTER);
  Connect(open_guide, "clicked", +[](GtkButton*, gpointer self) { static_cast<SukutWindow*>(self)->ShowSetup(0); }, this);
  adw_action_row_add_suffix(ADW_ACTION_ROW(setup), open_guide);
  adw_preferences_group_add(ADW_PREFERENCES_GROUP(shortcuts), setup);

  // Advanced.
  GtkWidget* advanced = group(L("Advanced", "متقدم"));
  GtkWidget* refresh = adw_action_row_new();
  adw_preferences_row_set_title(ADW_PREFERENCES_ROW(refresh), L("Refresh devices", "تحديث الأجهزة"));
  icon(refresh, "view-refresh-symbolic");
  GtkWidget* refresh_button = IconButton("view-refresh-symbolic", L("Refresh devices", "تحديث الأجهزة"));
  Connect(refresh_button, "clicked", +[](GtkButton*, gpointer self) {
    auto* s = static_cast<SukutWindow*>(self);
    s->Send({"refresh"}, [s](bool, const std::string&) { s->RefreshCatalog(); });
  }, this);
  adw_action_row_add_suffix(ADW_ACTION_ROW(refresh), refresh_button);
  adw_preferences_group_add(ADW_PREFERENCES_GROUP(advanced), refresh);
  GtkWidget* diagnostics = adw_action_row_new();
  adw_preferences_row_set_title(ADW_PREFERENCES_ROW(diagnostics), L("Diagnostics", "التشخيص"));
  adw_action_row_set_subtitle(ADW_ACTION_ROW(diagnostics), L("Copy details to include in a problem report", "نسخ التفاصيل لإرفاقها مع بلاغ عن مشكلة"));
  icon(diagnostics, "dialog-information-symbolic");
  GtkWidget* copy = IconButton("edit-copy-symbolic", L("Copy diagnostics", "نسخ التشخيص"));
  Connect(copy, "clicked", +[](GtkButton*, gpointer self) { static_cast<SukutWindow*>(self)->CopyDiagnostics(); }, this);
  adw_action_row_add_suffix(ADW_ACTION_ROW(diagnostics), copy);
  adw_preferences_group_add(ADW_PREFERENCES_GROUP(advanced), diagnostics);

  // About, last, like the phone.
  target=news_page_;
  auto* news=group("Sukut " SUKUT_VERSION);
  auto* about_group=group(L("About","حول"));
  GtkWidget* about = gtk_box_new(GTK_ORIENTATION_VERTICAL, 8);
  AddClasses(about, {"card", "about-card"});
  about_app_icon_ = gtk_image_new();
  gtk_image_set_pixel_size(GTK_IMAGE(about_app_icon_), 64);
  gtk_accessible_update_property(GTK_ACCESSIBLE(about_app_icon_), GTK_ACCESSIBLE_PROPERTY_LABEL, "Sukut", -1);
  gtk_box_append(GTK_BOX(about), about_app_icon_);
  auto centered = [](GtkWidget* label) { gtk_label_set_xalign(GTK_LABEL(label), 0.5); gtk_label_set_justify(GTK_LABEL(label), GTK_JUSTIFY_CENTER); return label; };
  gtk_box_append(GTK_BOX(about), centered(Label("سُكوت · Sukut", "about-name", false)));
  GtkWidget* version = centered(Label(SUKUT_VERSION, "dim-label", false));
  gtk_widget_set_direction(version, GTK_TEXT_DIR_LTR);
  gtk_widget_add_css_class(version, "caption");
  gtk_box_append(GTK_BOX(about), version);
  GtkWidget* developed = centered(Label(L("Developed by", "تطوير"), "dim-label", false));
  gtk_widget_add_css_class(developed, "caption");
  gtk_box_append(GTK_BOX(about), developed);
  GtkWidget* credit = BrandCredit();
  gtk_box_append(GTK_BOX(about), credit);
  GtkWidget* fonts = centered(Label(L("IBM Plex Sans Arabic · Handjet · SIL OFL", "IBM Plex Sans Arabic · Handjet · رخصة SIL OFL"),
                                    "dim-label"));
  gtk_widget_add_css_class(fonts, "caption");
  gtk_box_append(GTK_BOX(about), fonts);
  GtkWidget* list=gtk_box_new(GTK_ORIENTATION_VERTICAL,14);
  AddClasses(list,{"card","about-card"});
  const char* items[][2]={
    {"Filter your own videos and recordings, several at once. Each has its own mode and amplification.","رشّح مقاطعك وتسجيلاتك، عدة ملفات معًا. لكل ملف وضعه وتضخيمه."},
    {"Smart Mode adapts buffering and CPU saving to your computer.","يضبط الوضع الذكي التخزين المؤقت وتوفير المعالج حسب أداء جهازك."},
    {"Choose from four buffering levels and four CPU settings in manual mode.","اختر من أربعة مستويات للتخزين المؤقت وأربعة إعدادات للمعالج في الوضع اليدوي."},
    {"Custom Mix replaces Optimized. Advanced controls can mute each channel.","حلّ المزج المخصّص محل المحسّن، ويمكن كتم كل مسار في المزج المتقدم."},
    {"New visualizer, compact layout and protected amplification up to +20 dB.","موجات جديدة وواجهة مدمجة وتضخيم محمي حتى 20 ديسيبل."}};

  for (const auto& item : items) {
    GtkWidget* row = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 10);
    GtkWidget* bullet = gtk_label_new("•");
    AddClasses(bullet, {"mode-1", "heading"});
    gtk_widget_set_valign(bullet, GTK_ALIGN_START);
    gtk_box_append(GTK_BOX(row), bullet);
    GtkWidget* text = Label(L(item[0], item[1]));
    gtk_widget_set_hexpand(text, TRUE);
    gtk_box_append(GTK_BOX(row), text);
    gtk_box_append(GTK_BOX(list), row);
  }
  adw_preferences_group_add(ADW_PREFERENCES_GROUP(news),list);

  adw_preferences_group_add(ADW_PREFERENCES_GROUP(about_group), about);
  RenderAppIcon();
  return settings_page_;
}

// ----- navigation ----------------------------------------------------------

void SukutWindow::ShowPage(Page page) {
  if (page_ == Page::Files && page != Page::Files) files_->Leave();
  if (page == Page::Files) files_->Enter();
  page_ = page;
  bool phone=page==Page::Phone;
  bool files=page==Page::Files;
  bool audio=page==Page::Audio;
  bool settings=page==Page::Settings;
  bool appearance=page==Page::Appearance;
  gtk_stack_set_visible_child_name(GTK_STACK(pages_),audio?"audio":files?"files":phone?"phone":settings?"settings":appearance?"appearance":"news");
  gtk_widget_set_visible(help_button_,audio);
  gtk_widget_set_visible(performance_,audio);
  adw_window_title_set_title(ADW_WINDOW_TITLE(content_title_),audio?L("Audio","الصوت"):files?L("Filter a file","ترشيح ملف"):phone?L("Phone","الهاتف"):settings?L("Settings","الإعدادات"):appearance?L("Appearance","المظهر"):L("What’s New","الجديد"));
  gtk_list_box_select_row(GTK_LIST_BOX(nav_top_),audio?GTK_LIST_BOX_ROW(audio_row_):files?GTK_LIST_BOX_ROW(files_row_):phone?GTK_LIST_BOX_ROW(phone_row_):appearance?GTK_LIST_BOX_ROW(appearance_row_):nullptr);
  gtk_list_box_select_row(GTK_LIST_BOX(nav_bottom_),settings?GTK_LIST_BOX_ROW(settings_row_):page==Page::News?GTK_LIST_BOX_ROW(news_row_):nullptr);
  if(settings||audio)RefreshCatalog();

  if (phone) RefreshPhone();
}

void SukutWindow::ShowSidebar() { adw_overlay_split_view_set_show_sidebar(ADW_OVERLAY_SPLIT_VIEW(split_), TRUE); }

void SukutWindow::ScrollSettings(bool to_end) {
  if (GtkWidget* scrolled = FindScrolled(settings_page_)) {
    GtkAdjustment* adjustment = gtk_scrolled_window_get_vadjustment(GTK_SCROLLED_WINDOW(scrolled));
    gtk_adjustment_set_value(adjustment, to_end ? gtk_adjustment_get_upper(adjustment) - gtk_adjustment_get_page_size(adjustment) : 0);
  }
}

void SukutWindow::Welcome060(bool upgrading) {
  if (!link_) return; // captures must never write a user's upgrade state
  auto folder=std::filesystem::path(g_get_user_config_dir())/"sukut";
  auto marker=folder/"welcome-061";
  if (g_file_test(marker.c_str(),G_FILE_TEST_EXISTS)) return;
  if (!upgrading) {
    if (g_mkdir_with_parents(folder.c_str(),0700)==0)
      g_file_set_contents(marker.c_str(),"061",3,nullptr);
    return;
  }
  auto* dialog=adw_alert_dialog_new(L("Welcome to Sukut 0.6.1","مرحبًا بك في سُكوت 0.6.1"),
      L("Filter your own videos and recordings, too. Open Filter a file, add one file or many, and choose a mode for each. Your previous settings are still here.",
        "رشّح مقاطعك وتسجيلاتك أيضًا. افتح «ترشيح ملف» وأضف ملفًا أو عدة ملفات، ثم اختر وضعًا لكل منها. احتفظنا بإعداداتك السابقة."));
  auto* mark=gtk_image_new_from_icon_name(kAppId);
  gtk_image_set_pixel_size(GTK_IMAGE(mark),72);
  adw_alert_dialog_set_extra_child(ADW_ALERT_DIALOG(dialog),mark);
  adw_alert_dialog_add_response(ADW_ALERT_DIALOG(dialog),"news",L("What’s New","الجديد"));
  adw_alert_dialog_add_response(ADW_ALERT_DIALOG(dialog),"continue",L("Continue","متابعة"));
  adw_alert_dialog_set_response_appearance(ADW_ALERT_DIALOG(dialog),"continue",ADW_RESPONSE_SUGGESTED);
  adw_alert_dialog_set_default_response(ADW_ALERT_DIALOG(dialog),"continue");
  Connect(GTK_WIDGET(dialog),"response",+[](AdwAlertDialog*,const char* id,gpointer data){
    auto* s=static_cast<SukutWindow*>(data);
    s->Welcome060(false);
    if (g_str_equal(id,"news")) s->ShowPage(Page::News);
  },this);
  adw_dialog_present(ADW_DIALOG(dialog),window_);
}

void SukutWindow::OpenHelp() {
  if (help_) return;
  help_ = GTK_WIDGET(adw_dialog_new());
  adw_dialog_set_title(ADW_DIALOG(help_), L("Audio help", "دليل الصوت"));
  adw_dialog_set_content_width(ADW_DIALOG(help_), 900);
  adw_dialog_set_content_height(ADW_DIALOG(help_), 620);
  gtk_widget_set_size_request(help_, 360, 320);
  GtkWidget* view = adw_toolbar_view_new();
  GtkWidget* header = adw_header_bar_new();
  adw_header_bar_set_show_end_title_buttons(ADW_HEADER_BAR(header), FALSE);
  adw_header_bar_set_show_start_title_buttons(ADW_HEADER_BAR(header), FALSE);
  GtkWidget* done = gtk_button_new_with_label(L("Done", "تم"));
  gtk_widget_add_css_class(done, "suggested-action");
  Connect(done, "clicked", +[](GtkButton*, gpointer self) { static_cast<SukutWindow*>(self)->CloseHelp(); }, this);
  adw_header_bar_pack_end(ADW_HEADER_BAR(header), done);
  adw_toolbar_view_add_top_bar(ADW_TOOLBAR_VIEW(view), header);

  GtkWidget* columns = gtk_box_new(GTK_ORIENTATION_HORIZONTAL, 16);
  gtk_box_set_homogeneous(GTK_BOX(columns), TRUE);
  for (auto edge : {gtk_widget_set_margin_top, gtk_widget_set_margin_bottom, gtk_widget_set_margin_start, gtk_widget_set_margin_end}) edge(columns, 18);
  auto section = [](const std::string& title) {
    GtkWidget* box = gtk_box_new(GTK_ORIENTATION_VERTICAL, 10);
    gtk_box_append(GTK_BOX(box), Label(title, "help-section"));
    return box;
  };
  GtkWidget* modes = section(L("Audio modes", "أوضاع الصوت"));
  gtk_box_append(GTK_BOX(modes), HelpCard(kModeIcons[1], "mode-1", ModeName(1),
      {L("Removes music while keeping speech and other sounds.", "يزيل الموسيقى مع إبقاء الكلام والأصوات الأخرى."),
       L("A good starting point for everyday listening.", "خيار مناسب للاستماع اليومي."),
       L("Music Filter is not perfect. Some instruments may still be heard.", "مرشّح الموسيقى ليس مثاليًا. قد تبقى بعض الآلات مسموعة.")}));
  gtk_box_append(GTK_BOX(modes), HelpCard(kModeIcons[2], "mode-2", ModeName(2),
      {L("Removes music and lets you choose how much background sound remains.", "يزيل الموسيقى ويتيح لك تحديد مقدار أصوات الخلفية."),
       L("Use the Background level slider: lower for a quieter background, higher for more ambience.",
         "استخدم شريط «مستوى الخلفية»: خفّضه لخلفية أهدأ، وارفعه لسماع أصوات أكثر.")}));
  gtk_box_append(GTK_BOX(modes), HelpCard(kModeIcons[3], "mode-3", ModeName(3),
      {L("Focuses on speech by muting music and background sound.", "يركّز على الكلام بكتم الموسيقى وأصوات الخلفية."),
       L("Some sound effects may also disappear.", "قد تختفي بعض المؤثرات الصوتية أيضًا.")}));
  gtk_box_append(GTK_BOX(modes), HelpCard("system-shutdown-symbolic", "accent-text", L("Start and stop", "التشغيل والإيقاف"),
      {L("Choose a mode, then click Start. Click Stop to turn filtering off. Selecting a mode while stopped does not start audio.",
         "اختر وضعًا، ثم اضغط «تشغيل». اضغط «إيقاف» لإيقاف الترشيح. اختيار الوضع أثناء التوقف لا يبدأ معالجة الصوت.")}));
  GtkWidget* buffering = section(L("Audio buffering", "التخزين المؤقت للصوت"));
  gtk_box_append(GTK_BOX(buffering), HelpCard("dialog-information-symbolic", "accent-text", L("What does buffering do?", "ما هو التخزين المؤقت؟"),
      {L("Sukut keeps a short queue of processed sound ready to play. This helps sound stay smooth when your PC briefly gets busy.",
         "يُبقي سُكوت كمية قصيرة من الصوت المعالَج جاهزة للتشغيل، ليبقى الصوت سلسًا عندما ينشغل الحاسوب قليلًا.")}));
  gtk_box_append(GTK_BOX(buffering),HelpCard("io.github.altarafiya.Sukut-brain-symbolic","mode-1",L("Smart Mode","الوضع الذكي"),
      {L("Calibrates at startup and adjusts to the workload. Manual CPU saving can reduce filtering quality. Leave it off unless gaps persist at Maximum buffering.","يعاير الأداء عند بدء التشغيل. قد يقلّل توفير المعالج جودة الترشيح. اتركه متوقفًا ما لم يستمر التقطّع عند أقصى تخزين مؤقت.")}));
  gtk_box_append(GTK_BOX(buffering),HelpCard(kBufferIcons[4],"mode-2",L("High","مرتفع"),
      {L("Adds more headroom than Balanced with less delay than Maximum.","سعة إضافية بتأخير أقل من المستوى الأقصى.")}));
  gtk_box_append(GTK_BOX(buffering), HelpCard(kBufferIcons[0], "mode-1", L("Lowest · less waiting", "الأقل · انتظار أقصر"),
      {L("Adds the least buffering delay. Choose it if playback stays smooth.", "يضيف أقل تأخير للتخزين المؤقت. اختره إذا استمر الصوت بسلاسة.")}));
  gtk_box_append(GTK_BOX(buffering), HelpCard(kBufferIcons[1], "mode-2", L("Balanced · start here", "متوازن · ابدأ به"),
      {L("A little more delay, with more protection against short pauses. A good everyday choice.",
         "تأخير أكبر قليلًا مقابل حماية أفضل من التقطّع القصير. خيار مناسب للاستخدام اليومي.")}));
  gtk_box_append(GTK_BOX(buffering), HelpCard(kBufferIcons[2], "mode-3", L("Maximum · fewer interruptions", "الأكبر · انقطاعات أقل"),
      {L("Keeps more sound ready. Try it if audio still cuts out; it adds the most buffering delay.",
         "يُبقي صوتًا أكثر جاهزًا. جرّبه إذا استمر التقطّع؛ لكنه يضيف أكبر تأخير للتخزين المؤقت.")}));
  gtk_box_append(GTK_BOX(buffering), HelpCard("camera-video-symbolic", "accent-text", L("Audio delay and video sync", "تأخير الصوت وتزامن الفيديو"),
      {L("Delay means hearing a sound after the action that caused it. For example, lips move before you hear the words. This mismatch is called desync.",
         "التأخير هو سماع الصوت بعد الحدث الذي سبّبه، مثل تحرّك الشفاه قبل سماع الكلام. يُسمّى هذا عدم التزامن."),
       L("More buffering can increase that mismatch. Use the lowest setting that plays smoothly. Music removal itself also takes time; Lowest does not mean zero delay.",
         "قد يزيد التخزين المؤقت هذا الفارق. استخدم أقل خيار يعمل بسلاسة. إزالة الموسيقى نفسها تستغرق وقتًا أيضًا؛ لذا فالأقل لا يعني انعدام التأخير.")}));
  gtk_box_append(GTK_BOX(columns), modes);
  gtk_box_append(GTK_BOX(columns), buffering);
  GtkWidget* scroll = gtk_scrolled_window_new();
  gtk_scrolled_window_set_policy(GTK_SCROLLED_WINDOW(scroll), GTK_POLICY_NEVER, GTK_POLICY_AUTOMATIC);
  gtk_scrolled_window_set_child(GTK_SCROLLED_WINDOW(scroll), columns);
  gtk_widget_set_vexpand(scroll, TRUE);
  adw_toolbar_view_set_content(ADW_TOOLBAR_VIEW(view), scroll);
  adw_dialog_set_child(ADW_DIALOG(help_), view);
  // Start on Done, the default button (as on Windows), so focus never rests on the sheet itself.
  adw_dialog_set_default_widget(ADW_DIALOG(help_), done);
  adw_dialog_set_focus(ADW_DIALOG(help_), done);
  // Narrow: one column.
  AdwBreakpoint* narrow = adw_breakpoint_new(adw_breakpoint_condition_parse("max-width: 640sp"));
  adw_breakpoint_add_setters(narrow, G_OBJECT(columns), "orientation", GTK_ORIENTATION_VERTICAL, G_OBJECT(columns), "homogeneous", FALSE, nullptr);
  adw_dialog_add_breakpoint(ADW_DIALOG(help_), narrow);
  Connect(help_, "closed", +[](AdwDialog*, gpointer self) { static_cast<SukutWindow*>(self)->help_ = nullptr; }, this);
  adw_dialog_present(ADW_DIALOG(help_), window_);
}

void SukutWindow::CloseHelp() {
  if (help_) adw_dialog_close(ADW_DIALOG(help_));
}

// ----- rendering -----------------------------------------------------------

std::string SukutWindow::ModeName(int mode) const {
  switch (mode) {
    case 2: return L("Custom Mix", "مزج مخصّص");
    case 3: return L("Strict", "صارم");
    default: return L("Music Filter", "مرشّح الموسيقى");
  }
}

std::string SukutWindow::ErrorText(const std::string& raw) const {
  if (raw == "source_closed" || raw == "source app closed")
    return L("Source app closed. Select a mode for all system audio, or choose another Source app.",
             "أُغلق التطبيق المصدر. اختر وضعًا لصوت النظام بالكامل، أو اختر تطبيقًا مصدرًا آخر.");
  if (raw.rfind("Sukut's audio service", 0) == 0) return L(raw.c_str(), "توقفت خدمة صوت سُكوت عن الاستجابة.");
  return Ar() ? std::string("توقف الصوت عن الاستجابة. أعد تشغيل الصوت. (") + raw + ")" : raw;
}

// Problems filtering survives (the host's EngineState::notice).
std::string SukutWindow::NoticeText(const std::string& notice) const {
  const auto colon = notice.find(':');
  const std::string code = notice.substr(0, colon), detail = colon == std::string::npos ? "" : notice.substr(colon + 1);
  if (code == "feedback_loop")
    return detail + L(" sent Sukut's sound back into Sukut, so Sukut now plays to another output.",
                      " يعيد صوت سُكوت إلى سُكوت، لذا يشغّل سُكوت الصوت الآن على مخرج آخر.");
  if (code == "easyeffects_process_all")
    return std::string(L("EasyEffects processes all output streams, so ", "يعالج EasyEffects كل مسارات الإخراج، لذا يتجاوز ")) + detail +
           L(" skips Sukut.", " سُكوت.");
  if (code == "stream_pinned")
    return detail + L(" is set to play on a specific output, so it skips Sukut.", " مضبوط على مخرج صوت محدد، لذا يتجاوز سُكوت.");
  return {};
}

// The order that works: apps -> Sukut -> EasyEffects -> speakers. EasyEffects
// must not take apps itself, and must not follow the default output (Sukut's
// sink while Sukut runs), or the sound loops.
void SukutWindow::OpenEasyEffectsHelp() {
  AdwDialog* dialog = adw_alert_dialog_new(
      L("Sukut with EasyEffects", "سُكوت مع EasyEffects"),
      L("To hear EasyEffects while Sukut filters, the sound goes: apps → Sukut → EasyEffects → speakers.",
        "لتسمع EasyEffects أثناء ترشيح سُكوت، يمر الصوت هكذا: التطبيقات ← سُكوت ← EasyEffects ← السماعات."));
  // The steps, aligned to the reading direction (the alert's body is centred).
  GtkWidget* steps = gtk_box_new(GTK_ORIENTATION_VERTICAL, 10);
  for (const char* text : {
           L("1. In EasyEffects, open Preferences and turn off “Process all output streams”.",
             "1. في EasyEffects، افتح التفضيلات (Preferences) وأوقف خيار «Process all output streams»."),
           L("2. In EasyEffects’ PipeWire page, turn off “Use default output” and choose your speakers or headphones as its output device.",
             "2. في صفحة PipeWire في EasyEffects، أوقف «Use default output» واختر مكبر الصوت أو سماعات الرأس جهازًا لإخراجه."),
           L("3. In your system’s sound settings, choose “Easy Effects Sink” as the output.",
             "3. في إعدادات الصوت في نظامك، اختر «Easy Effects Sink» مخرجًا للصوت."),
           L("4. In Sukut, choose “Easy Effects Sink” under Audio output.", "4. في سُكوت، اختر «Easy Effects Sink» تحت مخرج الصوت."),
       }) {
    GtkWidget* label = gtk_label_new(text);
    gtk_label_set_wrap(GTK_LABEL(label), TRUE);
    gtk_label_set_xalign(GTK_LABEL(label), 0.0F);
    gtk_box_append(GTK_BOX(steps), label);
  }
  for (const char* text : {
           L("Headphones you connect while Sukut is on are used at once; when they disconnect, Sukut goes back to Easy Effects Sink.",
             "سماعات الرأس التي توصلها وسُكوت يعمل تُستخدم فورًا، وعند فصلها يعود سُكوت إلى Easy Effects Sink."),
           L("If an app still skips Sukut, it was moved to a specific output in the sound settings. Move it back to the default output there.",
             "إن ظلّ تطبيق يتجاوز سُكوت، فقد نُقل إلى مخرج محدد في إعدادات الصوت. أعده هناك إلى المخرج الافتراضي."),
       }) {
    GtkWidget* label = gtk_label_new(text);
    gtk_label_set_wrap(GTK_LABEL(label), TRUE);
    gtk_label_set_xalign(GTK_LABEL(label), 0.0F);
    gtk_widget_add_css_class(label, "dim-label");
    gtk_widget_set_margin_top(label, 6);
    gtk_box_append(GTK_BOX(steps), label);
  }
  adw_alert_dialog_set_extra_child(ADW_ALERT_DIALOG(dialog), steps);
  adw_alert_dialog_add_response(ADW_ALERT_DIALOG(dialog), "close", L("Close", "إغلاق"));
  adw_alert_dialog_set_default_response(ADW_ALERT_DIALOG(dialog), "close");
  adw_alert_dialog_set_close_response(ADW_ALERT_DIALOG(dialog), "close");
  adw_dialog_present(dialog, window_);
}

// A snap can't grant itself these connections, so until the Snap Store connects
// them automatically the user runs one command. snapctl exits 1 when not connected.
void SukutWindow::RefreshSnapAccess() {
  if (std::getenv("SNAP") == nullptr) return;
  const bool had_audio_missing = snap_audio_missing_;
  const std::string before = snap_command_;
  std::string command;
  bool audio_missing = false;
  for (const char* plug : {"pipewire", "audio-record", "raw-usb"}) {
    gint status = 0;
    const std::string line = std::string("snapctl is-connected ") + plug;
    if (!g_spawn_command_line_sync(line.c_str(), nullptr, nullptr, &status, nullptr)) continue;
    if (!WIFEXITED(status) || WEXITSTATUS(status) != 1) continue;
    command += (command.empty() ? "" : " && ") + std::string("sudo snap connect sukut:") + plug;
    if (std::string(plug) != "raw-usb") audio_missing = true;
  }
  snap_command_ = command;
  snap_audio_missing_ = audio_missing;
  if (before == snap_command_) return;
  if (had_audio_missing && !audio_missing && link_) Send({"refresh"}, [this](bool, const std::string&) { RefreshCatalog(); Poll(); });
  Render();
}

// The command, selectable, with a Copy button.
GtkWidget* SukutWindow::SnapCommandBox(GtkWidget** label_out) {
  GtkWidget* box = gtk_box_new(GTK_ORIENTATION_VERTICAL, 8);
  GtkWidget* label = gtk_label_new(snap_command_.c_str());
  gtk_label_set_selectable(GTK_LABEL(label), TRUE);
  gtk_label_set_wrap(GTK_LABEL(label), TRUE);
  gtk_label_set_wrap_mode(GTK_LABEL(label), PANGO_WRAP_WORD_CHAR);
  gtk_label_set_xalign(GTK_LABEL(label), 0.0F);
  gtk_widget_set_direction(label, GTK_TEXT_DIR_LTR);
  gtk_widget_add_css_class(label, "monospace");
  gtk_box_append(GTK_BOX(box), label);
  GtkWidget* copy = gtk_button_new_with_label(L("Copy command", "نسخ الأمر"));
  gtk_widget_add_css_class(copy, "suggested-action");
  gtk_widget_set_halign(copy, GTK_ALIGN_START);
  Connect(copy, "clicked", +[](GtkButton* b, gpointer self) {
    auto* s = static_cast<SukutWindow*>(self);
    gdk_clipboard_set_text(gtk_widget_get_clipboard(GTK_WIDGET(b)), s->snap_command_.c_str());
    gtk_button_set_label(b, s->L("Copied", "تم النسخ"));
  }, this);
  gtk_box_append(GTK_BOX(box), copy);
  if (label_out) *label_out = label;
  return box;
}

void SukutWindow::OpenSnapAccessHelp() {
  AdwDialog* dialog = adw_alert_dialog_new(
      L("Allow Sukut to use your audio", "اسمح لسُكوت باستخدام الصوت"),
      L("Snap apps can't give themselves this permission. Open Terminal, paste this command and press Enter. You only need to do this once.",
        "لا تستطيع تطبيقات Snap منح نفسها هذا الإذن. افتح الطرفية، والصق هذا الأمر، ثم اضغط Enter. تحتاج إلى ذلك مرة واحدة فقط."));
  adw_alert_dialog_set_extra_child(ADW_ALERT_DIALOG(dialog), SnapCommandBox(nullptr));
  adw_alert_dialog_add_response(ADW_ALERT_DIALOG(dialog), "close", L("Close", "إغلاق"));
  adw_alert_dialog_set_default_response(ADW_ALERT_DIALOG(dialog), "close");
  adw_alert_dialog_set_close_response(ADW_ALERT_DIALOG(dialog), "close");
  adw_dialog_present(dialog, window_);
}

std::string SukutWindow::OutputShown() const {
  if (!state_.output.empty()) return state_.output;
  if (!state_.chosen_output.empty()) return state_.chosen_output;
  return catalog_.default_output;
}

void SukutWindow::Apply(const HostState& state) {
  const bool first = !have_state_;
  const bool language_changed = state.language != state_.language;
  const bool raise = !first && state.raise_requests != state_.raise_requests;
  state_ = state;
  have_state_ = true;
  if (state_.mode != 0) selected_mode_ = state_.mode;
  else if (!command_) selected_mode_ = state_.preferred_mode;
  AdwStyleManager* manager = adw_style_manager_get_default();
  adw_style_manager_set_color_scheme(manager, state_.theme == "light" ? ADW_COLOR_SCHEME_FORCE_LIGHT
                                              : state_.theme == "dark" ? ADW_COLOR_SCHEME_FORCE_DARK
                                                                       : ADW_COLOR_SCHEME_DEFAULT);
  if (language_changed || built_arabic_ != Ar()) Build();
  if (raise) Present();
  if (first && !state_.setup_completed && setup_step_ < 0) ShowSetup(0);
  else if (first && state_.setup_completed) Welcome060(true);
  Render();
}

void SukutWindow::Apply(const Catalog& catalog) {
  catalog_ = catalog;
  Render();
}

void SukutWindow::Render() {
  if (!built_) return;
  applying_ = true;
  RenderStatus();
  RenderModes();
  RenderOutputs(outputs_list_);
  RenderApps();
  std::string source=state_.source_pid?L("App unavailable","التطبيق غير متاح"):L("All System Audio","كل أصوات النظام");
  for(auto& a:catalog_.apps)if(a.pid==state_.source_pid)source=a.name;
  auto output=OutputShown();
  for(auto& o:catalog_.outputs)if(o.name==output){output=o.description;break;}
  gtk_label_set_text(GTK_LABEL(device_value_),output.empty()?L("System default","الافتراضي"):output.c_str());
  gtk_label_set_text(GTK_LABEL(source_value_),source.c_str());
  gtk_label_set_text(GTK_LABEL(performance_label_),state_.buffering==3?L("Smart Mode","الوضع الذكي"):L("Performance","الأداء"));
  SetClass(performance_,"smart-text",state_.buffering==3);
  SetClass(window_,"compact",state_.compact);
  SetClass(pages_,"tinted",state_.tint);
  gtk_stack_set_transition_duration(GTK_STACK(pages_),state_.animations?155:0);
  adw_switch_row_set_active(ADW_SWITCH_ROW(compact_row_),state_.compact);
  adw_switch_row_set_active(ADW_SWITCH_ROW(tint_row_),state_.tint);
  adw_switch_row_set_active(ADW_SWITCH_ROW(animations_row_),state_.animations);
  RenderSettings();
  RenderSetup();
  RenderPhoneCard();
  // Problems: the source app closed, the engine needs attention, or a notice
  // filtering survives (an audio loop, an app pinned past Sukut).
  std::string banner;
  bool restart = false;
  banner_notice_ = false;
  banner_snap_ = snap_audio_missing_;
  if (banner_snap_) banner = L("Sukut needs your permission to use audio.", "يحتاج سُكوت إلى إذنك لاستخدام الصوت.");
  else if (!error_.empty()) { banner = ErrorText(error_); restart = error_ != "source app closed"; }
  else if (state_.state == 2) { banner = ErrorText(state_.attention); restart = state_.attention != "source_closed"; }
  else if (state_.mode != 0 && !state_.notice.empty()) { banner = NoticeText(state_.notice); banner_notice_ = !banner.empty(); }
  adw_banner_set_title(ADW_BANNER(banner_), banner.c_str());
  adw_banner_set_button_label(ADW_BANNER(banner_), banner_snap_ ? L("Allow access", "السماح بالوصول")
                                                   : banner_notice_ ? L("How to fix", "طريقة الإصلاح")
                                                   : restart       ? L("Restart audio", "إعادة تشغيل الصوت")
                                                                   : nullptr);
  adw_banner_set_revealed(ADW_BANNER(banner_), !banner.empty());
  const bool usable = !command_ && !state_.busy;
  for (GtkWidget* w : {power_button_, modes_list_, background_scale_, outputs_list_, apps_list_, refresh_button_, performance_, amp_scale_})
    gtk_widget_set_sensitive(w, usable);
  applying_ = false;
}

void SukutWindow::RenderStatus() {
  enum class Look { Off, On, Standby, Attention } look;
  if (state_.state == 2 || !error_.empty()) look = Look::Attention;
  // Standby (nothing playing) is not shown: Sukut simply stays On. Setup explains it once.
  else if (state_.mode != 0 || command_) look = Look::On;
  else look = Look::Off;
  // The Windows status words (ShellView.StatusText).
  std::string status;
  if (command_) status = L("Starting…", "جارٍ التشغيل…");
  else if (state_.busy) status = L("Preparing", "جارٍ التجهيز");
  else if (state_.reconnecting) status = L("Reconnecting", "إعادة الاتصال");
  else if (look == Look::Attention) status = L("Attention", "تنبيه");
  else if (look == Look::Standby) status = L("Standby", "استعداد");
  else status=state_.mode?L("Sukut is on","سُكوت يعمل"):L("Sukut is off","سُكوت متوقف");
  gtk_label_set_text(GTK_LABEL(status_title_),status.c_str());
  gtk_widget_set_size_request(wave_,-1,state_.compact?170:230);
  UpdateWave();

  Name(power_button_, state_.mode == 0 ? std::string(L("Turn on ", "تشغيل ")) + ModeName(selected_mode_) : L("Turn off Sukut", "إيقاف سُكوت"));
}

void SukutWindow::EnsureAdvancedMixControls() {
  if(advanced_mix_scales_[0])return;
  const char* mix_icons[] = {"audio-input-microphone-symbolic", "multimedia-player-symbolic", "audio-speakers-symbolic"};
  const char* mix_tones[] = {"accent-text", "mode-3", "mode-2"};
  for (int stem=0; stem<3; ++stem) {
    const char* name=stem==0?L("Voice", "الصوت البشري"):stem==1?L("Music", "الموسيقى"):L("Background", "الخلفية");
    GtkWidget* header=gtk_box_new(GTK_ORIENTATION_HORIZONTAL,8);
    gtk_box_append(GTK_BOX(header),Icon(mix_icons[stem],mix_tones[stem]));
    GtkWidget* label=Label(name,"section-heading",false); gtk_widget_set_hexpand(label,TRUE);
    gtk_widget_add_css_class(label,mix_tones[stem]); gtk_box_append(GTK_BOX(header),label);
    advanced_mix_values_[stem]=Label("",mix_tones[stem],false);
    gtk_widget_set_direction(advanced_mix_values_[stem],GTK_TEXT_DIR_LTR);
    gtk_box_append(GTK_BOX(header),advanced_mix_values_[stem]);
    gtk_box_append(GTK_BOX(advanced_mix_card_),header);
    advanced_mix_scales_[stem]=CommitScale(-21,10,&applying_,
      [this,stem](int db){gtk_label_set_text(GTK_LABEL(advanced_mix_values_[stem]),Gain(db).c_str());},
      [this,stem](int db){CommitAdvancedGain(stem,db);});
    gtk_widget_add_css_class(advanced_mix_scales_[stem],mix_tones[stem]); Name(advanced_mix_scales_[stem],name);
    gtk_box_append(GTK_BOX(advanced_mix_card_),advanced_mix_scales_[stem]);
  }
}

void SukutWindow::ExpandPlaybackForTest() {
  if (link_) return;
  for (auto* value : {device_value_,source_value_}) {
    auto* row=gtk_widget_get_ancestor(value,ADW_TYPE_EXPANDER_ROW);
    g_assert(row);
    adw_expander_row_set_expanded(ADW_EXPANDER_ROW(row),TRUE);
  }
}

void SukutWindow::VerifyMixSlidersForTest() {
  g_assert_null(link_);
  EnsureAdvancedMixControls();
  const HostState stale = state_;
  for (int stem=0; stem<3; ++stem) {
    auto* range=GTK_RANGE(advanced_mix_scales_[stem]);
    auto* adjustment=gtk_range_get_adjustment(range);
    g_assert_cmpfloat(gtk_adjustment_get_lower(adjustment),==,-21);
    g_assert_cmpfloat(gtk_adjustment_get_upper(adjustment),==,10);
    g_assert_cmpfloat(gtk_adjustment_get_step_increment(adjustment),==,1);
    auto* interaction=static_cast<CommitState*>(g_object_get_data(G_OBJECT(range),"commit"));
    interaction->pressed=true;
    gtk_range_set_value(range,-14);
    Apply(stale); // periodic host refresh during a live drag
    g_assert_cmpfloat(gtk_range_get_value(range),==,-14);
    g_assert_cmpstr(gtk_label_get_text(GTK_LABEL(advanced_mix_values_[stem])),==,"-14 dB");
    gtk_range_set_value(range,-20);
    Apply(stale);
    g_assert_cmpstr(gtk_label_get_text(GTK_LABEL(advanced_mix_values_[stem])),==,"-20 dB");
    gtk_range_set_value(range,-21);
    g_assert_cmpint(static_cast<int>(gtk_range_get_value(range)),==,-21);
    interaction->pressed=false;
  }
  Render();
  g_print("mix_slider_refresh=PASS range=-21..10 step=1 live_label=-14dB mute_below_minus_twenty\n");
}

void SukutWindow::RenderModes() {
  for(int m=1;m<=3;m++) {
    SetClass(mode_checks_[m-1],"current",selected_mode_==m);
    gtk_accessible_update_state(GTK_ACCESSIBLE(mode_checks_[m-1]),GTK_ACCESSIBLE_STATE_PRESSED,selected_mode_==m?GTK_ACCESSIBLE_TRISTATE_TRUE:GTK_ACCESSIBLE_TRISTATE_FALSE,-1);
  }
  gtk_widget_set_visible(background_card_, selected_mode_ == 2 && !state_.advanced_optimized);
  gtk_widget_set_visible(advanced_mix_card_, selected_mode_ == 2 && state_.advanced_optimized);
  if(state_.advanced_optimized)EnsureAdvancedMixControls();
  const int gains[]={state_.advanced_voice_db,state_.advanced_music_db,state_.advanced_background_db};
  for(int stem=0;stem<3 && advanced_mix_scales_[0];++stem) {
    const auto* interaction = static_cast<CommitState*>(g_object_get_data(G_OBJECT(advanced_mix_scales_[stem]),"commit"));
    // A host snapshot can arrive while dragging or during a keyboard commit.
    // Keep both the thumb and its label on the live value until that interaction ends.
    if (!interaction->pressed && !interaction->pause)
      gtk_range_set_value(GTK_RANGE(advanced_mix_scales_[stem]),std::clamp(gains[stem],-21,10));
    const int shown = static_cast<int>(std::lround(gtk_range_get_value(GTK_RANGE(advanced_mix_scales_[stem]))));
    gtk_label_set_text(GTK_LABEL(advanced_mix_values_[stem]),Gain(shown).c_str());
  }
  if (const auto* interaction = static_cast<CommitState*>(g_object_get_data(G_OBJECT(background_scale_), "commit")); !interaction->pressed && !interaction->pause)
    gtk_range_set_value(GTK_RANGE(background_scale_), state_.background_db);
  gtk_label_set_text(GTK_LABEL(background_value_), Gain(static_cast<int>(std::lround(gtk_range_get_value(GTK_RANGE(background_scale_))))).c_str());
}

void SukutWindow::RenderOutputs(GtkWidget* list) {
  if (!list) return;
  const std::string shown = OutputShown();
  std::string signature = shown + "|" + (Ar() ? "ar" : "en");
  for (const auto& o : catalog_.outputs) signature += "|" + o.name + "=" + o.description;
  const char* previous = static_cast<const char*>(g_object_get_data(G_OBJECT(list), "signature"));
  if (list == outputs_list_ && easyeffects_button_)
    gtk_widget_set_visible(easyeffects_button_, std::any_of(catalog_.outputs.begin(), catalog_.outputs.end(),
                                                            [](const auto& o) { return o.name == "easyeffects_sink"; }));
  if (previous && signature == previous) return;
  g_object_set_data_full(G_OBJECT(list), "signature", g_strdup(signature.c_str()), g_free);
  Clear(list);
  GtkWidget* group = nullptr;
  if (catalog_.outputs.empty()) {
    GtkWidget* row = adw_action_row_new();
    adw_preferences_row_set_title(ADW_PREFERENCES_ROW(row), catalog_.read ? L("No speakers or headphones found", "لم يُعثر على سماعات أو مكبر صوت")
                                                                          : L("Looking for devices…", "جارٍ البحث عن الأجهزة…"));
    gtk_widget_add_css_class(row, "dim-label");
    gtk_list_box_append(GTK_LIST_BOX(list), row);
    return;
  }
  for (const auto& output : catalog_.outputs) {
    const std::string lower = Lower(output.name + " " + output.description);
    // Headphones, a display or speakers, from the name (Windows 0.4's mapping); unknown names are speakers.
    const auto has = [&](const char* word) { return lower.find(word) != std::string::npos; };
    const char* icon = has("headphone") || has("headset") ? "audio-headphones-symbolic"
                       : has("hdmi") || has("displayport") || has("monitor") ? "video-display-symbolic"
                                                                                : "audio-speakers-symbolic";
    GtkWidget* check = nullptr;
    GtkWidget* row = RadioRow(output.description, "", Icon(icon), &check, group);
    if (!group) group = check;
    gtk_check_button_set_active(GTK_CHECK_BUTTON(check), output.name == shown);
    g_object_set_data_full(G_OBJECT(check), "output", g_strdup(output.name.c_str()), g_free);
    Connect(check, "toggled", +[](GtkCheckButton* c, gpointer self) {
      auto* s = static_cast<SukutWindow*>(self);
      if (!s->applying_ && gtk_check_button_get_active(c)) s->ChooseOutput(static_cast<const char*>(g_object_get_data(G_OBJECT(c), "output")));
    }, this);
    gtk_list_box_append(GTK_LIST_BOX(list), row);
  }
}

std::string SukutWindow::AppIcon(const std::string& name) {
  if (!icons_scanned_) {
    icons_scanned_ = true;
    GList* all = g_app_info_get_all();
    for (GList* item = all; item; item = item->next) {
      GAppInfo* info = G_APP_INFO(item->data);
      GIcon* icon = g_app_info_get_icon(info);
      if (!icon) continue;
      gchar* text = g_icon_to_string(icon);
      if (!text) continue;
      for (const char* key : {g_app_info_get_name(info), g_app_info_get_executable(info)}) {
        if (!key || !*key) continue;
        gchar* base = g_path_get_basename(key);
        app_icons_.emplace(Lower(base), text);
        g_free(base);
      }
      g_free(text);
    }
    g_list_free_full(all, g_object_unref);
  }
  const auto found = app_icons_.find(Lower(name));
  return found == app_icons_.end() ? std::string() : found->second;
}

void SukutWindow::RenderApps() {
  std::string signature = std::to_string(state_.source_pid) + "|" + (Ar() ? "ar" : "en");
  for (const auto& a : catalog_.apps) signature += "|" + std::to_string(a.pid) + "=" + a.name;
  const char* previous = static_cast<const char*>(g_object_get_data(G_OBJECT(apps_list_), "signature"));
  if (previous && signature == previous) return;
  g_object_set_data_full(G_OBJECT(apps_list_), "signature", g_strdup(signature.c_str()), g_free);
  Clear(apps_list_);
  std::vector<Catalog::App> apps{{0, L("All System Audio", "صوت النظام بالكامل")}};
  apps.insert(apps.end(), catalog_.apps.begin(), catalog_.apps.end());
  if (std::none_of(apps.begin(), apps.end(), [&](const auto& a) { return a.pid == state_.source_pid; }))
    apps.push_back({state_.source_pid, L("Selected app (unavailable)", "التطبيق المحدد (غير متاح)")});
  GtkWidget* group = nullptr;
  for (const auto& app : apps) {
    GtkWidget* icon;
    const std::string icon_text = app.pid ? AppIcon(app.name) : std::string();
    if (!icon_text.empty()) {
      GIcon* gicon = g_icon_new_for_string(icon_text.c_str(), nullptr);
      icon = gtk_image_new_from_gicon(gicon);
      if (gicon) g_object_unref(gicon);
      gtk_image_set_pixel_size(GTK_IMAGE(icon), 20);
    } else {
      icon = Icon(app.pid ? "application-x-executable-symbolic" : "computer-symbolic");
    }
    GtkWidget* check = nullptr;
    GtkWidget* row = RadioRow(app.name, "", icon, &check, group);
    if (!group) group = check;
    gtk_check_button_set_active(GTK_CHECK_BUTTON(check), app.pid == state_.source_pid);
    g_object_set_data(G_OBJECT(check), "pid", GUINT_TO_POINTER(app.pid));
    Connect(check, "toggled", +[](GtkCheckButton* c, gpointer self) {
      auto* s = static_cast<SukutWindow*>(self);
      if (!s->applying_ && gtk_check_button_get_active(c)) s->ChooseApp(GPOINTER_TO_UINT(g_object_get_data(G_OBJECT(c), "pid")));
    }, this);
    gtk_list_box_append(GTK_LIST_BOX(apps_list_), row);
  }
}

void SukutWindow::RenderBuffering(GtkWidget* group) {
  if (group) adw_toggle_group_set_active_name(ADW_TOGGLE_GROUP(group), std::to_string(std::clamp(state_.buffering, 0, 4)).c_str());
}

void SukutWindow::RenderSettings() {
  adw_combo_row_set_selected(ADW_COMBO_ROW(language_row_), Ar() ? 1 : 0);
  adw_combo_row_set_selected(ADW_COMBO_ROW(theme_row_), state_.theme == "light" ? 1 : state_.theme == "dark" ? 2 : 0);
  // Without a tray, closing the window always exits Sukut.
  adw_switch_row_set_active(ADW_SWITCH_ROW(tray_row_), state_.close_to_tray && state_.tray_available);
  gtk_widget_set_sensitive(tray_row_, state_.tray_available);
  adw_action_row_set_subtitle(ADW_ACTION_ROW(tray_row_),
      state_.tray_available ? L("Closing the window keeps Sukut in the tray.", "إغلاق النافذة يُبقي سُكوت في منطقة الإشعارات.")
                            : L("No tray is available. On GNOME, install and enable the AppIndicator extension; until then, closing the window exits Sukut.",
                                "لا تتوفر منطقة إشعارات. على GNOME، ثبّت إضافة AppIndicator وفعّلها؛ وحتى ذلك الحين يخرج سُكوت عند إغلاق النافذة."));
  adw_switch_row_set_active(ADW_SWITCH_ROW(autostart_row_), state_.start_with_system);
  if (!static_cast<CommitState*>(g_object_get_data(G_OBJECT(amp_scale_), "commit"))->pressed)
    gtk_range_set_value(GTK_RANGE(amp_scale_), state_.amplification_db);
  gtk_label_set_text(GTK_LABEL(amp_value_), Gain(static_cast<int>(std::lround(gtk_range_get_value(GTK_RANGE(amp_scale_))))).c_str());
}

// ----- host commands -------------------------------------------------------

void SukutWindow::Send(std::vector<std::string> fields, std::function<void(bool, const std::string&)> done) {
  if (!link_) { if (done) done(true, ""); return; }
  link_->Send(std::move(fields), [done](bool ok, const std::string& payload) { if (done) done(ok, payload); });
}

void SukutWindow::Poll() {
  if (!link_ || polling_) return;
  if (!gtk_widget_get_mapped(window_) && have_state_) return;
  if (GdkSurface* surface = gtk_native_get_surface(GTK_NATIVE(window_)))
    if (have_state_ && std::getenv("SNAP") == nullptr && (gdk_toplevel_get_state(GDK_TOPLEVEL(surface)) & GDK_TOPLEVEL_STATE_MINIMIZED)) return;
  polling_ = true;
  Send({"read"}, [this](bool ok, const std::string& payload) {
    polling_ = false;
    if (ok) Apply(HostState::From(Json::Parse(payload)));
  });
}

void SukutWindow::RefreshCatalog() {
  if (!link_) return;
  Send({"apps"}, [this](bool ok, const std::string& payload) {
    if (!ok) { catalog_.read = false; Render(); return; }
    const Catalog fresh = Catalog::From(Json::Parse(payload));
    if (!(fresh == catalog_) || !catalog_.read) Apply(fresh);
  });
}

void SukutWindow::Select(int mode) {
  if (command_ || !link_) return;
  command_ = true;
  error_.clear();
  Render();
  Send({"select", std::to_string(mode), state_.chosen_output, std::to_string(state_.source_pid), std::to_string(state_.buffering),
        std::to_string(state_.background_db),state_.advanced_optimized?"1":"0",std::to_string(state_.advanced_voice_db),
        std::to_string(state_.advanced_music_db),std::to_string(state_.advanced_background_db)},
       [this](bool ok, const std::string& payload) {
         command_ = false;
         if (!ok) error_ = payload;
         Render();
         Poll();
       });
}

void SukutWindow::Save(const std::string& key, const std::string& value) {
  Send({"settings", key + "=" + value}, [this](bool ok, const std::string& error) {
    if (!ok) Toast(error);
    Poll();
  });
}

void SukutWindow::ChooseMode(int mode) {
  selected_mode_ = mode;
  // As on Windows beta.14: a new mode switches live while on; while off it is only remembered.
  if (state_.mode != 0) Select(mode);
  else { state_.preferred_mode = mode; Save("PreferredMode", std::to_string(mode)); }
  Render();
}

void SukutWindow::ChooseOutput(const std::string& name) {
  state_.chosen_output = name;
  if (state_.mode != 0) Select(state_.mode);
  else Save("Output", name);
}

void SukutWindow::ChooseApp(std::uint32_t pid) {
  state_.source_pid = pid;
  if (state_.mode != 0) Select(state_.mode);
  else Save("SourcePid", std::to_string(pid));
}

void SukutWindow::ChooseBuffering(int level) {
  state_.buffering = level;
  if (state_.mode != 0) Select(state_.mode);
  else Save("Buffering", std::to_string(level));
}

void SukutWindow::CommitBackground(int db) {
  if (db == state_.background_db) return;
  state_.background_db = db;
  if (state_.mode == 2) Select(2);
  else Save("OptimizedBackgroundDb", std::to_string(db));
}

void SukutWindow::CommitAdvancedGain(int stem, int db) {
  db=std::clamp(db,-21,10);
  int& saved=stem==0?state_.advanced_voice_db:stem==1?state_.advanced_music_db:state_.advanced_background_db;
  if(saved==db)return;
  saved=db;
  if(state_.mode==2)Select(2);
  else Save(stem==0?"AdvancedVoiceDb":stem==1?"AdvancedMusicDb":"AdvancedBackgroundDb",std::to_string(db));
}
void SukutWindow::SetAdvancedMix(bool enabled) {
  if(state_.advanced_optimized==enabled)return;
  // Start with the same exact music mute as standard mode.
  if(enabled) { state_.advanced_voice_db=0;state_.advanced_music_db=-21;state_.advanced_background_db=state_.background_db; }
  state_.advanced_optimized=enabled;
  Send({"settings",std::string("AdvancedOptimized=")+(enabled?"1":"0"),"AdvancedVoiceDb="+std::to_string(state_.advanced_voice_db),
      "AdvancedMusicDb="+std::to_string(state_.advanced_music_db),"AdvancedBackgroundDb="+std::to_string(state_.advanced_background_db)},
      [this,enabled](bool ok,const std::string& error){
        if(!ok){state_.advanced_optimized=!enabled;Toast(error);Render();return;}
        selected_mode_=2;
        if(state_.mode!=0)Select(2);else {Save("PreferredMode","2");Render();}
      });
}

void SukutWindow::CommitAmplification(int db) {
  if (db == state_.amplification_db) return;
  state_.amplification_db = db;
  Send({"amp", std::to_string(db)}, [this](bool ok, const std::string& error) { if (!ok) Toast(error); Poll(); });
}

void SukutWindow::SetLanguage(bool arabic) {
  if (arabic == Ar()) return;
  state_.language = arabic ? "ar" : "en";
  Save("Language", state_.language);
  // Rebuild after this signal returns: the row that sent it is part of the old build.
  g_idle_add([](gpointer self) -> gboolean {
    auto* s = static_cast<SukutWindow*>(self);
    s->Build();
    return G_SOURCE_REMOVE;
  }, this);
}

void SukutWindow::SetTheme(const std::string& theme) {
  state_.theme = theme;
  adw_style_manager_set_color_scheme(adw_style_manager_get_default(), theme == "light" ? ADW_COLOR_SCHEME_FORCE_LIGHT
                                                                      : theme == "dark" ? ADW_COLOR_SCHEME_FORCE_DARK
                                                                                        : ADW_COLOR_SCHEME_DEFAULT);
  Save("Theme", theme);
}

void SukutWindow::Toast(const std::string& text) {
  if (!text.empty()) adw_toast_overlay_add_toast(ADW_TOAST_OVERLAY(toasts_), adw_toast_new(text.c_str()));
}

void SukutWindow::OpenSoundSettings() {
  const char* desktop = std::getenv("XDG_CURRENT_DESKTOP");
  const bool plasma = desktop && std::string(desktop).find("KDE") != std::string::npos;
  GError* error = nullptr;
  if (!g_spawn_command_line_async(plasma ? "systemsettings kcm_pulseaudio" : "gnome-control-center sound", &error)) {
    Toast(L("Sound settings could not be opened.", "تعذّر فتح إعدادات الصوت."));
    if (error) g_error_free(error);
  }
}

void SukutWindow::CopyDiagnostics() {
  const auto& s = state_;
  std::string text = std::string("Sukut ") + SUKUT_VERSION + " (Linux)\n";
  text += "GTK " + std::to_string(gtk_get_major_version()) + "." + std::to_string(gtk_get_minor_version()) + "." +
          std::to_string(gtk_get_micro_version()) + ", libadwaita " + std::to_string(adw_get_major_version()) + "." +
          std::to_string(adw_get_minor_version()) + "." + std::to_string(adw_get_micro_version()) + "\n";
  text += "mode=" + std::to_string(s.mode) + " state=" + std::to_string(s.state) + " standby=" + std::to_string(s.standby) +
          " attention=" + s.attention + "\n";
  text += "output=" + s.output + " chosen=" + s.chosen_output + " sourcePid=" + std::to_string(s.source_pid) +
          " buffering=" + std::to_string(s.buffering) + "\n";
  text += "underruns=" + std::to_string(s.underruns) + " fallbacks=" + std::to_string(s.fallbacks) +
          " prioritySet=" + std::to_string(s.priority_set) + " trayAvailable=" + std::to_string(s.tray_available) + "\n";
  text += "outputs=" + std::to_string(catalog_.outputs.size()) + " apps=" + std::to_string(catalog_.apps.size()) + "\n";
  gdk_clipboard_set_text(gtk_widget_get_clipboard(window_), text.c_str());
  Toast(L("Diagnostics copied", "نُسخ التشخيص"));
}

namespace {
GdkTexture* IconTexture(const app_icon::Choice& choice, int size) {
  auto* surface = app_icon::Render(choice, size);
  cairo_surface_flush(surface);
  const int w = cairo_image_surface_get_width(surface), h = cairo_image_surface_get_height(surface);
  const int stride = cairo_image_surface_get_stride(surface);
  GBytes* bytes = g_bytes_new(cairo_image_surface_get_data(surface), static_cast<gsize>(stride) * h);
  GdkTexture* texture = gdk_memory_texture_new(w, h, GDK_MEMORY_DEFAULT, bytes, stride);
  g_bytes_unref(bytes);
  cairo_surface_destroy(surface);
  return texture;
}
}  // namespace

void SukutWindow::RenderAppIcon() {
  if (!icon_marks_) return;
  const app_icon::Choice current = app_icon::Load();
  auto show_icon = [&current](GtkWidget* image, int size) {
    GdkTexture* texture = IconTexture(current, size);
    gtk_image_set_from_paintable(GTK_IMAGE(image), GDK_PAINTABLE(texture));
    g_object_unref(texture);
  };
  show_icon(about_app_icon_, 64);
  if (sidebar_app_icon_) show_icon(sidebar_app_icon_, 32);
  for (GtkWidget* box : {icon_marks_, icon_colors_})
    while (GtkWidget* child = gtk_widget_get_first_child(box)) gtk_box_remove(GTK_BOX(box), child);
  auto choose = [](GtkWidget* button, gpointer self) {
    auto* s = static_cast<SukutWindow*>(self);
    app_icon::Choice next = app_icon::Load();
    if (const char* mark = static_cast<const char*>(g_object_get_data(G_OBJECT(button), "mark"))) next.mark = mark;
    if (const char* color = static_cast<const char*>(g_object_get_data(G_OBJECT(button), "color"))) next.color = color;
    std::string error;
    if (!app_icon::Apply(next, error)) s->Toast(error);
    else if (!InSandbox())
      s->Toast(s->L("App icon changed. Some desktops show it after you sign in again.",
                    "تغيّرت أيقونة التطبيق. تظهر في بعض أسطح المكتب بعد تسجيل الدخول مجددًا."));
    // Rebuild after the click has finished.
    g_idle_add_once(+[](gpointer data) { static_cast<SukutWindow*>(data)->RenderAppIcon(); }, s);
  };
  for (const auto& mark : app_icon::kMarks) {
    GtkWidget* button = gtk_toggle_button_new();
    gtk_widget_add_css_class(button, "flat");
    gtk_widget_add_css_class(button, "icon-choice");
    GdkTexture* texture = IconTexture({mark.id, current.color}, 112);
    GtkWidget* picture = gtk_picture_new_for_paintable(GDK_PAINTABLE(texture));
    g_object_unref(texture);
    gtk_widget_set_size_request(picture, 38, 38);
    gtk_picture_set_content_fit(GTK_PICTURE(picture), GTK_CONTENT_FIT_CONTAIN);
    gtk_button_set_child(GTK_BUTTON(button), picture);
    gtk_toggle_button_set_active(GTK_TOGGLE_BUTTON(button), current.mark == mark.id);
    Name(button, L(mark.en, mark.ar));
    g_object_set_data(G_OBJECT(button), "mark", const_cast<char*>(mark.id));
    g_signal_connect(button, "clicked", G_CALLBACK(+choose), this);
    gtk_box_append(GTK_BOX(icon_marks_), button);
  }
  for (const auto& color : app_icon::kColors) {
    GtkWidget* button = gtk_toggle_button_new();
    AddClasses(button, {"circular", "color-choice"});
    gtk_widget_set_size_request(button, 28, 28);
    GtkCssProvider* fill = gtk_css_provider_new();
    gtk_css_provider_load_from_string(fill, (std::string("button { background: ") + color.hex + "; }").c_str());
    gtk_style_context_add_provider(gtk_widget_get_style_context(button), GTK_STYLE_PROVIDER(fill), GTK_STYLE_PROVIDER_PRIORITY_APPLICATION);
    g_object_unref(fill);
    gtk_toggle_button_set_active(GTK_TOGGLE_BUTTON(button), current.color == color.id);
    Name(button, L(color.en, color.ar));
    g_object_set_data(G_OBJECT(button), "color", const_cast<char*>(color.id));
    g_signal_connect(button, "clicked", G_CALLBACK(+choose), this);
    gtk_box_append(GTK_BOX(icon_colors_), button);
  }
}

void SukutWindow::ExportAppIcon() {
  auto* dialog = gtk_file_dialog_new();
  gtk_file_dialog_set_initial_name(dialog, "Sukut.png");
  auto* texture = IconTexture(app_icon::Load(), 512);
  g_object_set_data_full(G_OBJECT(dialog), "sukut-icon", gdk_texture_save_to_png_bytes(texture),
                         +[](gpointer bytes) { g_bytes_unref(static_cast<GBytes*>(bytes)); });
  g_object_unref(texture);
  gtk_file_dialog_save(dialog, GTK_WINDOW(window_), nullptr, +[](GObject* source, GAsyncResult* result, gpointer data) {
    auto* overlay = ADW_TOAST_OVERLAY(data);
    GError* error = nullptr;
    GFile* file = gtk_file_dialog_save_finish(GTK_FILE_DIALOG(source), result, &error);
    if (file) {
      gsize length = 0;
      auto* bytes = static_cast<GBytes*>(g_object_get_data(source, "sukut-icon"));
      const char* contents = static_cast<const char*>(g_bytes_get_data(bytes, &length));
      g_file_replace_contents(file, contents, length, nullptr, FALSE, G_FILE_CREATE_NONE, nullptr, nullptr, &error);
      g_object_unref(file);
    }
    if (error && !g_error_matches(error, GTK_DIALOG_ERROR, GTK_DIALOG_ERROR_DISMISSED))
      adw_toast_overlay_add_toast(overlay, adw_toast_new(error->message));
    g_clear_error(&error);
    g_object_unref(overlay);
  }, g_object_ref(toasts_));
  g_object_unref(dialog);
}

}  // namespace sukut::window
