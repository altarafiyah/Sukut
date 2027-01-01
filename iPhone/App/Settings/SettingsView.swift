import SwiftUI

/// Settings, one of the three places of the bar. Everything takes effect at once.
struct SettingsView: View {
    let browser: BrowserController
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.openURL) private var open
    @Bindable private var preferences = Preferences.shared
    @State private var blocking = AdRules.shared.isOn
    @State private var asking = false
    @State private var clearing = false

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 10) {
                    PageTitle(L("Settings", "الإعدادات")).padding(.bottom, -10)
                    look
                    SectionTitle(L("Apps", "التطبيقات")).padding(.top, 16)
                    apps
                    SectionTitle(L("Help", "المساعدة")).padding(.top, 16)
                    help
                    let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
                    Text(L("Sukut", "سُكوت") + " " + isolated(version)).font(.footnote).foregroundStyle(Color.detail).frame(maxWidth: .infinity).padding(.top, 14)
                }
                .padding(.horizontal, Theme.margin).padding(.bottom, 20).frame(maxWidth: 620).frame(maxWidth: .infinity)
            }
            .disabled(clearing).toolbar(.hidden, for: .navigationBar)
            .containerBackground(.clear, for: .navigation)
        }
        .tint(.sukut)
        .onAppear { blocking = AdRules.shared.isOn }
        .onChange(of: browser.bar.section) { blocking = AdRules.shared.isOn }
    }

    private var look: some View {
        SettingsCard {
            choice("circle.lefthalf.filled", L("Appearance", "المظهر"), "appearance", $preferences.appearance) { $0.title }
            RowLine()
            choice("square.grid.2x2", L("Size of apps on Home", "حجم التطبيقات في الرئيسية"), "app-size", $preferences.appSize) { $0.title }
            RowLine()
            NavigationLink { IconChooser() } label: { SettingsRow("app", L("App icon", "أيقونة التطبيق"), leads: true) { AppIcon.current.preview(size: 34) } }.accessibilityIdentifier("choose-icon")
            RowLine()
            Button { if let url = URL(string: UIApplication.openSettingsURLString) { open(url) } } label: {
                SettingsRow("globe", L("Language", "اللغة"), away: true) { Text(L("English", "العربية")).foregroundStyle(Color.detail) }
            }.accessibilityHint(L("Opens iPhone Settings", "يفتح إعدادات iPhone")).accessibilityIdentifier("language")
        }
    }

    private var apps: some View {
        SettingsCard {
            SettingsRow("shield", L("Block ads", "حجب الإعلانات"), L("Some ads may still appear.", "قد تظهر بعض الإعلانات.")) {
                Toggle(L("Block ads", "حجب الإعلانات"), isOn: Binding { blocking } set: { blocking = $0; browser.setAdBlocking($0) }).labelsHidden().tint(.sukut).accessibilityIdentifier("block-ads")
            }
            RowLine()
            Button { browser.go(.home); browser.bar.editing = true } label: { SettingsRow("square.and.pencil", L("Edit apps on Home", "تعديل تطبيقات الرئيسية"), leads: true) }.accessibilityIdentifier("edit-apps")
            RowLine()
            Button { asking = true } label: { SettingsRow("rectangle.portrait.and.arrow.right", L("Sign out of all apps", "تسجيل الخروج من كل التطبيقات")) { if clearing { ProgressView() } } }.accessibilityIdentifier("sign-out")
                .confirmationDialog(L("Sign out of all apps?", "هل تريد تسجيل الخروج من كل التطبيقات؟"), isPresented: $asking, titleVisibility: .visible) {
                    Button(L("Sign out", "تسجيل الخروج"), role: .destructive, action: signOut)
                    Button(L("Cancel", "إلغاء"), role: .cancel) {}
                } message: { Text(L("This clears what websites keep in Sukut and where you left each app. Your apps stay on Home.", "يمسح هذا ما تحفظه المواقع في سُكوت ومكان توقّفك في كل تطبيق. تبقى تطبيقاتك في الرئيسية.")) }
        }
    }

    private var help: some View {
        SettingsCard {
            Button { browser.showTour() } label: { SettingsRow("play", L("Take the tour again", "إعادة الجولة"), leads: true) }.accessibilityIdentifier("show-intro")
            RowLine()
            NavigationLink { SettingsHelp() } label: { SettingsRow("questionmark.circle", L("Questions and answers", "أسئلة وأجوبة"), leads: true) }.accessibilityIdentifier("help")
        }
    }

    /// Three choices beside each other, or below each other in the largest texts.
    private func choice<T: CaseIterable & Identifiable & Hashable>(_ symbol: String, _ title: String, _ id: String, _ value: Binding<T>, name: @escaping (T) -> String) -> some View where T.AllCases: RandomAccessCollection {
        VStack(alignment: .leading, spacing: 4) {
            SettingsRow(symbol, title).padding(.bottom, -6)
            Group {
                if type.isAccessibilitySize {
                    VStack(spacing: 0) {
                        ForEach(T.allCases) { one in
                            Button { value.wrappedValue = one } label: {
                                HStack { Text(name(one)); Spacer(); if value.wrappedValue == one { Image(systemName: "checkmark").foregroundStyle(Color.sukut) } }.frame(minHeight: 48).contentShape(.rect)
                            }.accessibilityAddTraits(value.wrappedValue == one ? .isSelected : [])
                        }
                    }.padding(.leading, 6)
                } else {
                    Picker(title, selection: value) { ForEach(T.allCases) { Text(name($0)).tag($0) } }.pickerStyle(.segmented).controlSize(.large)
                }
            }.padding(.horizontal, 16).padding(.bottom, 16).accessibilityIdentifier(id)
        }.sensoryFeedback(.selection, trigger: value.wrappedValue)
    }

    private func signOut() {
        clearing = true
        browser.signOut {
            clearing = false
            browser.bar.say("checkmark", L("Signed out of all apps", "سُجّل خروجك من كل التطبيقات"))
        }
    }
}

private struct SettingsCard<Content: View>: View {
    @ViewBuilder var content: Content
    var body: some View {
        VStack(alignment: .leading, spacing: 0) { content }.buttonStyle(RowStyle())
            .background(Color.card).clipShape(.rect(cornerRadius: Theme.radius, style: .continuous))
    }
}
private struct RowStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { configuration.label.background(configuration.isPressed ? Color.fill : .clear) }
}
private struct RowLine: View { var body: some View { Color.line.opacity(0.7).frame(height: 0.7).padding(.leading, 52) } }

private struct SettingsRow<End: View>: View {
    @Environment(\.dynamicTypeSize) private var type
    let symbol: String, title: String, detail: String?
    /// Leads to another page, or out of Sukut.
    let leads: Bool, away: Bool
    let end: End
    init(_ symbol: String, _ title: String, _ detail: String? = nil, leads: Bool = false, away: Bool = false, @ViewBuilder end: () -> End = { EmptyView() }) {
        self.symbol = symbol; self.title = title; self.detail = detail; self.leads = leads; self.away = away; self.end = end()
    }
    var body: some View {
        HStack(spacing: 12) {
            if !type.isAccessibilitySize { Image(systemName: symbol).font(.system(size: 18)).foregroundStyle(Color.sukut).frame(width: 24).accessibilityHidden(true) }
            VStack(alignment: .leading, spacing: 2) {
                Text(title).foregroundStyle(Color.primary)
                if let detail { Text(detail).font(.footnote).foregroundStyle(Color.detail) }
            }.multilineTextAlignment(.leading).fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 4)
            end
            if leads || away { Image(systemName: leads ? "chevron.forward" : "arrow.up.forward").font(.footnote.weight(.semibold)).foregroundStyle(Color.detail).accessibilityHidden(true) }
        }.padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 54).contentShape(.rect)
    }
}
