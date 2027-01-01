import SwiftUI

/// The glass bar at the bottom: Home, Files and Settings, or inside an app Back, the س and the apps.
/// It gets small while a page scrolls, but the س always stays. Messages appear above it, one at a time.
struct BrowserBar: View {
    @Environment(\.accessibilityReduceMotion) private var still
    let browser: BrowserController, store: AppStore
    @Bindable var model: BarModel
    @Namespace private var glass
    @Namespace private var thumb

    var body: some View {
        VStack(spacing: 12) {
            Spacer(minLength: 0)
            if !model.hidden || model.word != nil { message.padding(.horizontal, 16 + model.sides) }
            if !model.hidden { bar }
        }
        .padding(.bottom, model.hidden ? model.bottom + 80 : 0)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        // Touches are compared with places in this view (PassingView).
        .coordinateSpace(.named("whole"))
        .animation(still ? .easeInOut(duration: 0.15) : .smooth(duration: 0.38), value: model.small)
        .animation(still ? .easeInOut(duration: 0.15) : .smooth(duration: 0.38), value: model.inApp)
        .animation(still ? .easeInOut(duration: 0.15) : .snappy(duration: 0.4), value: above)
    }

    private var bar: some View {
        GlassEffectContainer(spacing: 0) {
            if model.inApp { inside } else { sections }
        }
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("whole")) } action: { model.touches["bar"] = $0 }
        .padding(.bottom, model.small ? max(8, model.bottom - 14) : max(12, model.bottom - 8)).padding(.top, 10)
        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { browser.barMeasured($0) }
        .dynamicTypeSize(...DynamicTypeSize.xLarge)
    }

    // MARK: Home, Files and Settings

    private var sections: some View {
        HStack(spacing: 0) {
            ForEach(Place.allCases, id: \.self) { one in
                let chosen = model.section == one
                Button { browser.go(one) } label: {
                    VStack(spacing: 5) {
                        Image(systemName: symbol(one)).font(.system(size: 18, weight: .medium)).frame(height: 20)
                            .overlay(alignment: .topTrailing) { if one == .files, !chosen, waiting { Circle().fill(Color.sukut).frame(width: 7, height: 7).offset(x: 6, y: -2) } }
                        Text(one == .files ? filesTitle : title(one)).font(.system(size: 11, weight: .semibold)).monospacedDigit().lineLimit(1).minimumScaleFactor(0.7)
                    }
                    .foregroundStyle(chosen ? Color.sukut : .primary)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background { if chosen { Capsule().fill(Color.fill).matchedGeometryEffect(id: "thumb", in: thumb) } }
                    .contentShape(.capsule)
                }
                .buttonStyle(.plain).accessibilityLabel(title(one)).accessibilityValue(one == .files ? filesValue : "").accessibilityAddTraits(chosen ? .isSelected : [])
                .accessibilityIdentifier(["tab-home", "tab-files", "tab-settings"][one.rawValue])
                .accessibilityShowsLargeContentViewer { Label(title(one), systemImage: symbol(one)) }
            }
        }
        .padding(4).frame(width: 296, height: 62)
        .animation(still ? nil : .snappy(duration: 0.4), value: model.section).sensoryFeedback(.selection, trigger: model.section)
        .glassEffect(.regular.interactive(), in: .capsule).glassEffectID("bar", in: glass)
        .accessibilityElement(children: .contain)
    }
    private func symbol(_ one: Place) -> String { ["house", "folder", "gearshape"][one.rawValue] }
    private func title(_ one: Place) -> String { [L("Home", "الرئيسية"), L("Files", "الملفات"), L("Settings", "الإعدادات")][one.rawValue] }
    /// Copies go on while the person does something else, so the bar says how far they are.
    private var waiting: Bool { FileList.shared.saving || !FileList.shared.unshared.isEmpty }
    private var filesTitle: String { FileList.shared.saving ? percent(FileList.shared.share) : title(.files) }
    private var filesValue: String { FileList.shared.saving ? percent(FileList.shared.share) : waiting ? L("Copy ready", "نسختك جاهزة") : "" }

    // MARK: Inside an app

    private var state: SoundState { store.page?.state ?? (browser.sukut.isOn ? .idle : .off) }
    private var inside: some View {
        HStack(spacing: 0) {
            if !model.small { side("chevron.backward", L("Back", "رجوع"), "app-back") { browser.goBack() }.transition(.opacity) }
            SukutButton(state: state, width: model.small ? 28 : 36, open: { browser.showSukut() }, switched: { Preferences.shared.hintSeen = true; model.say(browser.sukut.isOn ? "waveform" : "speaker.wave.2", browser.sukut.isOn ? L("Sukut is on", "سُكوت يعمل") : L("Original sound", "الصوت الأصلي")) })
            if !model.small { side("square.grid.2x2", L("Apps", "التطبيقات"), "app-home") { browser.showHome() }.transition(.opacity) }
        }
        .frame(width: model.small ? 84 : 274, height: model.small ? 44 : 56)
        .overlay(alignment: .bottom) { progress }
        .clipShape(.capsule).contentShape(.capsule)
        .glassEffect(.regular.interactive(), in: .capsule).glassEffectID("bar", in: glass)
        .accessibilityElement(children: .contain)
    }
    private func side(_ symbol: String, _ label: String, _ id: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: symbol).font(.system(size: 18, weight: .semibold)).frame(width: 68).frame(maxHeight: .infinity).contentShape(.rect) }
            .buttonStyle(.plain).accessibilityLabel(label).accessibilityIdentifier(id).accessibilityShowsLargeContentViewer { Label(label, systemImage: symbol) }
    }
    @ViewBuilder private var progress: some View {
        if let page = store.page, page.loading, page.progress < 1 {
            GeometryReader { space in Capsule().fill(browser.sukut.mode.color).frame(width: space.size.width * page.progress, height: 2.5).frame(maxHeight: .infinity, alignment: .bottomLeading) }
                .animation(.easeOut(duration: 0.25), value: page.progress).allowsHitTesting(false).accessibilityHidden(true)
        }
    }

    // MARK: Messages above the bar

    private enum Above: Equatable { case word(UUID), trouble, offer(String), hint }
    private var above: Above? {
        if let word = model.word { return .word(word.id) }
        guard model.inApp, let page = store.page, page.problem == nil else { return nil }
        if page.state.staysMuted, model.trouble != page.id { return .trouble }
        if let site = offer { return .offer(site.host) }
        return !Preferences.shared.hintSeen && !page.loading && !model.small ? .hint : nil
    }
    /// The website in front, while it is not on Home. A search is not offered.
    private var offer: Site? {
        guard let page = store.page, let url = page.url, !page.loading, !Sites.shared.contains(url), let site = Sites.site(for: url), !model.declined.contains(site.host), !site.host.hasPrefix("google."), !site.host.contains(".google.") else { return nil }
        return site
    }
    @ViewBuilder private var message: some View {
        Group {
            switch above {
            case .word: if let word = model.word { said(word) }
            case .trouble: trouble
            case .offer: if let site = offer { offered(site) }
            case .hint: hint
            case nil: EmptyView()
            }
        }
        .transition(still ? .opacity : .opacity.combined(with: .offset(y: 14)).combined(with: .scale(scale: 0.96)))
        .onGeometryChange(for: CGRect.self) { $0.frame(in: .named("whole")) } action: { model.touches["message"] = $0 }
        .onChange(of: above == nil, initial: true) { if above == nil { model.touches["message"] = nil } }
    }

    private func said(_ word: BarModel.Word) -> some View {
        HStack(spacing: 10) {
            Image(systemName: word.symbol).font(.system(size: 15, weight: .semibold)).accessibilityHidden(true)
            Text(word.text).font(.subheadline.weight(.semibold)).lineLimit(2)
            if let undo = word.undo {
                Button { model.forget(); undo() } label: { Text(L("Undo", "تراجع")).font(.subheadline.weight(.semibold)).foregroundStyle(Color.sukut).padding(.horizontal, 14).frame(minHeight: 48).contentShape(.rect) }
                    .buttonStyle(.plain).padding(.trailing, -14).accessibilityIdentifier("undo")
            }
        }
        .padding(.horizontal, 18).frame(minHeight: 48).glassEffect(.regular, in: .rect(cornerRadius: 24, style: .continuous))
    }

    /// Says plainly why it is quiet, and what the person can do.
    private var trouble: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top, spacing: 12) {
                Image(systemName: "speaker.slash.fill").foregroundStyle(Color.caution).padding(.top, 2).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 3) {
                    Text(state.title).font(.subheadline.weight(.semibold))
                    Text(L("Sukut can’t filter it, so it stays muted.", "لا يستطيع سُكوت ترشيحه، لذلك يبقى مكتومًا.")).font(.footnote).foregroundStyle(Color.glassDetail)
                }.fixedSize(horizontal: false, vertical: true).accessibilityElement(children: .combine)
                Spacer(minLength: 0)
                close { model.trouble = store.page?.id }
            }
            Button { browser.sukut.isOn = false; model.say("speaker.wave.2", L("Original sound", "الصوت الأصلي")) } label: {
                Text(L("Turn off to hear the original", "أوقف سُكوت لسماع الأصل")).font(.subheadline.weight(.semibold)).padding(.horizontal, 14).padding(.vertical, 10).frame(maxWidth: .infinity, minHeight: 44).background(Color.fill, in: .rect(cornerRadius: 22, style: .continuous)).contentShape(.rect)
            }.buttonStyle(.plain).accessibilityIdentifier("trouble-off")
        }
        .padding(16).frame(maxWidth: 380).glassEffect(.regular, in: .rect(cornerRadius: 26, style: .continuous)).accessibilityElement(children: .contain)
    }

    private func offered(_ site: Site) -> some View {
        HStack(spacing: 0) {
            Button { browser.addToHome(site) } label: {
                HStack(spacing: 11) {
                    Image(systemName: "plus").font(.system(size: 17, weight: .semibold)).foregroundStyle(Color.ink).frame(width: 40, height: 40).background(Color.sukut, in: .circle).accessibilityHidden(true)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(L("Add \(isolated(site.name)) to Home", "أضف \(isolated(site.name)) إلى الرئيسية")).font(.subheadline.weight(.semibold)).lineLimit(2).minimumScaleFactor(0.8)
                        Text(isolated(site.host)).font(.caption).foregroundStyle(Color.glassDetail).lineLimit(1).truncationMode(.head)
                    }
                }.padding(.leading, 6).padding(.vertical, 6).contentShape(.rect)
            }.buttonStyle(.plain).accessibilityIdentifier("add-to-home")
            close { model.declined.insert(site.host) }
        }
        .glassEffect(.regular.interactive(), in: .rect(cornerRadius: 26, style: .continuous)).accessibilityElement(children: .contain)
    }

    private var hint: some View {
        HStack(spacing: 0) {
            VStack(spacing: 3) {
                HStack(spacing: 6) {
                    // The letter is drawn, so that it looks the same in both languages.
                    Text(L("Tap", "اضغط")); Seen().frame(width: 20).foregroundStyle(browser.sukut.mode.color).accessibilityLabel(L("the Sukut button", "زرّ سُكوت")); Text(L("to change the mode", "لتغيير الوضع"))
                }.font(.subheadline.weight(.semibold))
                Text(L("Hold it to turn Sukut off or on", "اضغط مطوّلًا لإيقاف سُكوت أو تشغيله")).font(.footnote).foregroundStyle(Color.glassDetail)
            }.multilineTextAlignment(.center).padding(.leading, 20).padding(.vertical, 12).accessibilityElement(children: .combine)
            close { Preferences.shared.hintSeen = true }
        }
        .glassEffect(.regular, in: .rect(cornerRadius: 26, style: .continuous))
    }
    private func close(_ action: @escaping () -> Void) -> some View {
        Button(action: action) { Image(systemName: "xmark").font(.system(size: 13, weight: .semibold)).foregroundStyle(Color.glassDetail).frame(width: 44, height: 44).contentShape(.rect) }
            .buttonStyle(.plain).accessibilityLabel(L("Close", "إغلاق"))
    }
}

/// Covers a page that did not open.
struct PageNotice: View {
    @Environment(\.dynamicTypeSize) private var type
    let store: AppStore
    var body: some View {
        ScrollView {
            if let page = store.page, let problem = page.problem {
                VStack(spacing: 14) {
                    // The largest texts need the room, so that the button stays above the bar.
                    if !type.isAccessibilitySize { Image(systemName: problem.symbol).font(.system(size: 44, weight: .regular)).foregroundStyle(Color.detail).padding(.bottom, 6).accessibilityHidden(true) }
                    Text(problem.title).font(.title2.weight(.semibold))
                    if !page.host.isEmpty { Text(isolated(page.host)).font(.subheadline).foregroundStyle(Color.detail) }
                    Text(problem.detail).foregroundStyle(Color.detail)
                    Button(L("Try again", "إعادة المحاولة")) { page.browser?.reload() }.buttonStyle(MainButtonStyle()).frame(maxWidth: 320).padding(.top, 12)
                }.multilineTextAlignment(.center).padding(.horizontal, 32).padding(.vertical, type.isAccessibilitySize ? 12 : 32).frame(maxWidth: .infinity)
            }
        }
        .defaultScrollAnchor(.center, for: .alignment).scrollBounceBehavior(.basedOnSize).background(Color.page)
    }
}
