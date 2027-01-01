import SwiftUI

/// Where everything in the tour is. A page is drawn in a fixed height and only made smaller on a small iPhone.
struct TourSpace {
    static let high: CGFloat = 436
    let size: CGSize, top: CGFloat, bottom: CGFloat
    /// "Continue" keeps this place on every page.
    var button: CGFloat { size.height - max(bottom + 4, 20) - 56 }
    /// The words end above the button, and have room for two lines of title and three of text.
    var words: CGFloat { button - 26 }
    var stage: CGRect { let y = top + 54; return CGRect(x: 24, y: y, width: size.width - 48, height: max(150, words - (size.height < 720 ? 148 : 172) - y)) }
    var scale: CGFloat { min(1, stage.height / Self.high) }
    /// The width a page can use before it is made smaller.
    var wide: CGFloat { min(stage.width / scale, 420) }
}

/// What the tour shows now. Nothing here changes Sukut itself before the tour ends.
@MainActor @Observable final class Tour {
    enum Page: Int, CaseIterable { case welcome, music, button, ads, apps }
    static let standard: Set<String> = ["youtube", "instagram", "tiktok", "gallery"]
    /// On the first visit the picked apps become Home. Later they are only added to it.
    let first: Bool
    var page: Page
    var picked: Set<String>
    /// The first page's picture has ended. Until then "Continue" is not there.
    var opened: Bool
    let began = Date.now

    /// The music in the sample video is gone.
    var clean = false
    /// The last of it has gone too. Only now the page says so.
    var quiet = false
    /// Shown here only. The real mode stays. Nothing means Off.
    var mode: PageFilter.Mode? = .music
    var panel = false
    /// The person chose a mode, so the finger leaves.
    var tried = false
    var finger: Int?
    var pressed = false
    var gone: Set<Int> = []
    var shaking: Int?
    var landed = 0

    init(step: Int, first: Bool, still: Bool) {
        self.first = first
        page = Page(rawValue: step) ?? .welcome
        opened = still || step > 0
        picked = first ? Self.standard : []
    }
    func has(_ app: Site) -> Bool { !first && Sites.shared.has(app) }
    /// The standard apps go to Home also when the tour was skipped.
    func keep() { Sites.shared.pick(picked, first: first) }
    /// A page begins from the start each time it comes.
    func begin(_ next: Page) {
        clean = false; quiet = false; mode = .music; panel = false; tried = false; finger = nil; pressed = false; gone = []; shaking = nil; landed = 0
        page = next
    }
}

/// The tour: five short pages, always dark. Every page plays by itself, and "Continue" is in the same place on each.
struct IntroView: View {
    let done: () -> Void
    @State private var tour: Tour
    @State private var leaving = false
    @AccessibilityFocusState private var reading: Bool
    @Environment(\.accessibilityReduceMotion) private var still
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.verticalSizeClass) private var height

    init(step: Int = 0, first: Bool, done: @escaping () -> Void) {
        self.done = done
        _tour = State(initialValue: Tour(step: step, first: first, still: UIAccessibility.isReduceMotionEnabled))
    }
    private var simple: Bool { type >= .xxxLarge || height == .compact }
    private var glow: [Int] {
        switch tour.page {
        case .welcome, .apps: GlowView.colors(.music)
        case .music: [0x2F7DFF, 0xC04A82, 0x4B48C9]
        case .button: GlowView.colors(tour.mode)
        case .ads: [0xCF7A3A, 0xB9446E, 0x4543B4]
        }
    }

    var body: some View {
        GeometryReader { frame in
            let space = TourSpace(size: CGSize(width: frame.size.width, height: frame.size.height + frame.safeAreaInsets.top + frame.safeAreaInsets.bottom), top: frame.safeAreaInsets.top, bottom: frame.safeAreaInsets.bottom)
            // The largest texts and a phone held sideways get a page that scrolls, with the same words and choices.
            if simple { plain } else { stage(space).ignoresSafeArea() }
        }
        .background { TourGlow(colors: glow).ignoresSafeArea() }
        .foregroundStyle(.white).tint(.sukut).environment(\.colorScheme, .dark)
        .task {
            guard !tour.opened else { return }
            // Nobody has to watch who cannot see it, or gets the simple page.
            if !simple, !UIAccessibility.isVoiceOverRunning { try? await Task.sleep(for: .seconds(TourLetter.seconds)) }
            withAnimation(.smooth(duration: 0.55)) { tour.opened = true }
        }
        .task(id: tour.page) { reading = true; if !simple { await play(tour.page) } }
        .accessibilityAction(.escape) { back() }
    }

    private func stage(_ space: TourSpace) -> some View {
        ZStack(alignment: .topLeading) {
            ZStack {
                if tour.page == .welcome, !tour.opened { TourLetter(start: tour.began).frame(width: space.size.width, height: 320).position(x: space.wide / 2, y: 206) }
                TourPage(tour: tour, wide: space.wide, still: still).id(tour.page).transition(.opacity)
                letter.position(place(space.wide))
                if tour.page == .button, let finger = tour.finger { TourFinger(pressed: tour.pressed).position(TourButton.finger(finger, space.wide)).transition(.opacity) }
            }
            .frame(width: space.wide, height: TourSpace.high).scaleEffect(space.scale).position(x: space.stage.midX, y: space.stage.midY)
            words.frame(width: min(space.size.width - 56, 460), alignment: .leading).frame(width: space.size.width, height: space.words, alignment: .bottom)
            header.padding(.top, space.top + 2).padding(.horizontal, 10)
            forward.padding(.horizontal, 24).frame(width: space.size.width).offset(y: space.button)
        }
        .frame(width: space.size.width, height: space.size.height, alignment: .topLeading)
    }

    // MARK: The letter that goes along

    /// One letter, large at first, then below the video. It ends as the button in the bar of an app, as in Sukut itself, and stays there.
    private var letter: some View {
        let round = tour.page == .music, off = tour.page == .button && tour.mode == nil
        return ZStack {
            Circle().fill(Color.sukut).frame(width: 72, height: 72).scaleEffect(round ? 1 : 0.4).opacity(round ? 1 : 0).shadow(color: .black.opacity(0.28), radius: 10, y: 5)
            Group {
                if tour.page.rawValue >= Tour.Page.button.rawValue { SukutMark(state: off ? .off : .filtering, mode: tour.mode ?? .music, width: 36) } else {
                    Seen().frame(width: tour.page == .welcome ? TourLetter.width : 42).foregroundStyle(tour.page == .welcome ? Color.white : .ink)
                }
            }
            .opacity(tour.page == .welcome && !tour.opened || tour.page.rawValue > Tour.Page.button.rawValue ? 0 : 1)
        }
        .animation(nil, value: tour.opened)
        .accessibilityHidden(true).allowsHitTesting(false)
    }
    private func place(_ wide: CGFloat) -> CGPoint {
        let y: CGFloat = switch tour.page { case .welcome: 206; case .music: 252; default: TourButton.bar }
        return CGPoint(x: wide / 2, y: y)
    }

    // MARK: The same tour as a list, without the moving picture

    private var plain: some View {
        VStack(spacing: 0) {
            header.padding(.horizontal, 10)
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    if !type.isAccessibilitySize, tour.page == .welcome || tour.page == .button { Seen().frame(width: 72).foregroundStyle(Color.sukut).accessibilityHidden(true) }
                    words
                    if tour.page == .apps {
                        LazyVGrid(columns: [GridItem(.adaptive(minimum: type.isAccessibilitySize ? 130 : 84), spacing: 10, alignment: .top)], spacing: 20) {
                            ForEach(TourApps.offers) { AppPick(app: $0, tour: tour) }
                        }
                    }
                }.padding(24).frame(maxWidth: 620, alignment: .leading).frame(maxWidth: .infinity)
            }.scrollBounceBehavior(.basedOnSize).id(tour.page).transition(.asymmetric(insertion: .opacity, removal: .identity)).accessibilityIdentifier("intro-page")
            forward.padding(.horizontal, 24).padding(.vertical, 8)
        }
    }

    // MARK: The parts of every page

    private var header: some View {
        ZStack {
            HStack(spacing: 6) {
                ForEach(Tour.Page.allCases, id: \.self) { page in Capsule().fill(.white.opacity(page == tour.page ? 1 : 0.32)).frame(width: page == tour.page ? 20 : 6, height: 6) }
            }.accessibilityElement().accessibilityLabel(L("Page \(tour.page.rawValue + 1) of \(Tour.Page.allCases.count)", "الصفحة \(tour.page.rawValue + 1) من \(Tour.Page.allCases.count)"))
            HStack {
                let first = tour.page == .welcome
                Button(action: back) { Image(systemName: "chevron.backward").font(.system(size: 18, weight: .semibold)).frame(width: 48, height: 48).contentShape(.rect) }
                    .buttonStyle(.plain).opacity(first ? 0 : 1).disabled(first).accessibilityHidden(first).accessibilityLabel(L("Back", "رجوع")).accessibilityIdentifier("intro-back")
                Spacer()
                Button(action: finish) { Text(L("Skip", "تخطّي")).font(.body.weight(.medium)).lineLimit(1).padding(.horizontal, 12).frame(minWidth: 48, minHeight: 48).contentShape(.rect) }
                    .buttonStyle(.plain).foregroundStyle(.white.opacity(0.8)).dynamicTypeSize(...DynamicTypeSize.accessibility1).accessibilityIdentifier("intro-skip")
            }
        }
    }
    /// Before the first picture has ended there is no button at all, also not for VoiceOver. Its place stays free, so nothing moves when it comes.
    private var forward: some View {
        ZStack {
            if tour.opened {
                Button(action: next) {
                    Text(tour.page == .apps ? L("Start", "ابدأ") : L("Continue", "متابعة")).font(.headline).foregroundStyle(Color.black)
                        .padding(.vertical, 14).padding(.horizontal, 20).frame(maxWidth: .infinity, minHeight: 56).background(.white, in: .capsule).contentShape(.capsule)
                }
                .buttonStyle(PressStyle()).accessibilityIdentifier("intro-next")
                .transition(.opacity.combined(with: .offset(y: still ? 0 : 12)))
            }
        }
        .frame(maxWidth: 520, minHeight: 56)
        .sensoryFeedback(.impact(weight: .light), trigger: tour.opened) { $1 }
    }
    private var words: some View {
        let (title, text) = said
        return VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.largeTitle.weight(.bold)).minimumScaleFactor(0.8).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader).accessibilityFocused($reading).accessibilityIdentifier("intro-title")
            // Two lines stay reserved, so that the title rests while the text below it changes.
            ZStack(alignment: .topLeading) {
                if !simple { Text("\n").font(.body).accessibilityHidden(true) }
                Text(text).font(.body).foregroundStyle(.white.opacity(0.74)).fixedSize(horizontal: false, vertical: true).id(text)
                    .transition(.asymmetric(insertion: .opacity.animation(.easeOut(duration: 0.3).delay(0.1)), removal: .opacity.animation(.easeOut(duration: 0.1))))
            }
        }
        .multilineTextAlignment(.leading)
        .id(tour.page)
        .transition(.asymmetric(insertion: .opacity.combined(with: .offset(y: still ? 0 : 14)).animation(.smooth(duration: 0.5).delay(0.12)), removal: .opacity.animation(.easeOut(duration: 0.12))))  // two texts on top of each other can't be read
    }
    private var said: (String, String) {
        switch tour.page {
        case .welcome: (L("Enjoy the internet. Without the music.", "استمتع بالإنترنت، بلا موسيقى."), L("Sukut silences the music and keeps the voices.", "سُكوت يُسكت الموسيقى ويُبقي الكلام."))
        case .music: (L("Music goes. Voices stay.", "تذهب الموسيقى ويبقى الكلام."), L("While you watch, on this iPhone. Some instruments may still be heard.", "أثناء المشاهدة وعلى هذا الـ iPhone. قد يظلّ صوت بعض الآلات مسموعًا."))
        case .button: (L("One button, always there.", "زر واحد، معك دائمًا."), simple ? L("Tap the letter س to change the mode or to turn Sukut off.", "اضغط على الحرف س لتغيير الوضع أو لإيقاف سُكوت.") : modeText)
        case .ads: (L("Far fewer ads.", "إعلانات أقل بكثير."), L("Sukut clears them for you. Some may still appear.", "يزيلها سُكوت عنك. قد يظهر بعضها."))
        case .apps: (L("Choose your apps.", "اختر تطبيقاتك."), L("iPhone lets Sukut filter only what you open inside it.", "لا يسمح الـ iPhone لسُكوت بترشيح إلا ما تفتحه داخله."))
        }
    }
    private var modeText: String {
        switch tour.mode {
        case .music: L("Music Filter: voices and background stay.", "مرشّح الموسيقى: يبقى الكلام والخلفية.")
        case .custom: L("Custom Mix: you set how loud the background is.", "مزج مخصّص: تضبط أنت مستوى الخلفية.")
        case .strict: L("Strict: only voices stay.", "صارم: يبقى الكلام فقط.")
        case nil: L("Off: you hear the original sound.", "إيقاف: تسمع الصوت الأصلي.")
        }
    }

    // MARK: Going on

    private var turn: Animation { still ? .easeInOut(duration: 0.2) : .spring(duration: 0.62, bounce: 0.12) }
    private func next() {
        guard tour.opened, !leaving else { return }
        guard let page = Tour.Page(rawValue: tour.page.rawValue + 1) else { return finish() }
        withAnimation(turn) { tour.begin(page) }
    }
    private func back() {
        guard !leaving, let page = Tour.Page(rawValue: tour.page.rawValue - 1) else { return }
        withAnimation(turn) { tour.begin(page) }
    }
    private func finish() {
        guard !leaving else { return }
        leaving = true
        tour.keep()
        done()
    }

    // MARK: What each page does by itself

    /// Ends when the page changes: a cancelled wait throws, and nothing after it happens.
    private func play(_ page: Tour.Page) async {
        do {
            switch page {
            case .welcome: break
            case .music: try await playMusic()
            case .button: try await playButton()
            case .ads: try await playAds()
            case .apps: try await playApps()
            }
        } catch {}
    }
    private func wait(_ seconds: Double) async throws { try await Task.sleep(for: .seconds(seconds)) }

    private func playMusic() async throws {
        if still { tour.clean = true; tour.quiet = true; return }
        while true {
            try await wait(2.2)
            tour.clean = true
            try await wait(1.3)
            withAnimation(.smooth(duration: 0.4)) { tour.quiet = true }
            try await wait(5)
            tour.clean = false
            withAnimation(.smooth(duration: 0.4)) { tour.quiet = false }
        }
    }
    private func playButton() async throws {
        if still { tour.panel = true; return }
        try await wait(0.7)
        withAnimation(.easeOut(duration: 0.25)) { tour.finger = -1 }
        try await wait(0.45)
        try await press()
        withAnimation(.spring(duration: 0.45, bounce: 0.18)) { tour.panel = true }
        try await wait(1.5)
        let order: [PageFilter.Mode?] = [.custom, .strict, nil, .music]
        var turn = 0
        while !tour.tried {
            withAnimation(.smooth(duration: 0.55)) { tour.finger = (turn + 1) % 4 }
            try await wait(0.6)
            guard !tour.tried else { break }
            try await press()
            withAnimation(.smooth(duration: 0.4)) { tour.mode = order[turn % 4] }
            turn += 1
            try await wait(2.1)
        }
        withAnimation(.easeOut(duration: 0.2)) { tour.finger = nil }
    }
    private func press() async throws {
        withAnimation(.easeOut(duration: 0.12)) { tour.pressed = true }
        try await wait(0.14)
        withAnimation(.easeOut(duration: 0.25)) { tour.pressed = false }
    }
    private func playAds() async throws {
        if still { try await wait(1.2); withAnimation(.easeInOut(duration: 0.3)) { tour.gone = [0, 1, 2] }; return }
        try await wait(1.1)
        for ad in [1, 0, 2] {
            withAnimation(.easeIn(duration: 0.34)) { tour.shaking = ad }
            try await wait(0.34)
            _ = withAnimation(.smooth(duration: 0.6).delay(0.1)) { tour.gone.insert(ad) }
            tour.shaking = nil
            try await wait(1.05)
        }
    }
    private func playApps() async throws {
        if still { tour.landed = TourApps.offers.count; return }
        try await wait(0.3)
        for i in 1...TourApps.offers.count {
            withAnimation(.spring(duration: 0.6, bounce: 0.24)) { tour.landed = i }
            try await wait(0.055)
        }
    }
}

/// The light behind Home, stronger and in the colors of the page.
private struct TourGlow: UIViewRepresentable {
    let colors: [Int]
    func makeUIView(context: Context) -> GlowView { let view = GlowView(); view.own = colors; return view }
    func updateUIView(_ view: GlowView, context: Context) { if view.own != colors { view.own = colors } }
}

// MARK: - The pages

private struct TourPage: View {
    let tour: Tour, wide: CGFloat, still: Bool
    var body: some View {
        ZStack(alignment: .top) {
            Color.clear
            switch tour.page {
            case .welcome: EmptyView()
            case .music: TourMusic(tour: tour, still: still).accessibilityHidden(true)
            case .button: TourButton(tour: tour, wide: wide, still: still)
            case .ads: TourAds(tour: tour, wide: wide, still: still).accessibilityHidden(true)
            case .apps: TourApps(tour: tour, wide: wide)
            }
        }
    }
}

/// A film that moves very slowly, like a calm shot.
private struct Shot: View {
    let scene: TourFilm.Scene, still: Bool
    @State private var far = false
    var body: some View {
        Color.clear.overlay { TourFilm(scene: scene).scaleEffect(far ? 1.13 : 1.04).offset(x: far ? 7 : -5) }.clipped()
            .onAppear { if !still { withAnimation(.easeInOut(duration: 16).repeatForever(autoreverses: true)) { far = true } } }
    }
}

private struct TourMusic: View {
    let tour: Tour, still: Bool
    @State private var said = 0
    private let line = L("Every morning the valley wakes slowly.", "كل صباح يستيقظ الوادي على مهل.").split(separator: " ").map(String.init)

    var body: some View {
        VStack(spacing: 0) {
            Shot(scene: .valley, still: still).frame(height: 252)
                .overlay(alignment: .bottom) {
                    HStack(spacing: 4.5) { ForEach(line.indices, id: \.self) { i in Text(line[i]).opacity(i < said || still ? 1 : 0) } }
                        .font(.system(size: 16, weight: .semibold)).lineLimit(1).minimumScaleFactor(0.7).shadow(color: .black.opacity(0.5), radius: 4, y: 1).padding(.horizontal, 18).padding(.bottom, 54)
                }
                .clipShape(.rect(cornerRadius: 26, style: .continuous))
            TourSound(clean: tour.clean, still: still).frame(height: 104).padding(.top, 52)
            Text(tour.quiet ? L("Music removed", "بلا موسيقى") : L("With music", "مع الموسيقى")).font(.system(size: 14, weight: .semibold)).foregroundStyle(tour.quiet ? Color.sukut : TourArt.music)
                .id(tour.quiet).transition(.opacity).frame(height: 22)
        }
        .task {
            // The voice goes on, whatever happens to the music.
            guard !still else { return }
            while (try? await Task.sleep(for: .seconds(said == 0 ? 0.4 : said == line.count ? 1.7 : 0.34))) != nil {
                withAnimation(.easeOut(duration: 0.22)) { said = said == line.count ? 0 : said + 1 }
            }
        }
    }
}

/// A video inside an app, the three kinds of sound in it, and the modes that the letter opens.
private struct TourButton: View {
    static let bar: CGFloat = 398
    private static let modes: [PageFilter.Mode?] = [.music, .custom, .strict, nil], row: CGFloat = 316
    let tour: Tour, wide: CGFloat, still: Bool
    @Namespace private var place

    /// The middle of a mode, or of the letter for -1. In Arabic the first mode is on the right.
    static func finger(_ i: Int, _ wide: CGFloat) -> CGPoint {
        guard i >= 0 else { return CGPoint(x: wide / 2 + 6, y: bar + 10) }
        return CGPoint(x: 14 + (wide - 28) * (CGFloat(i) + 0.5) / 4 + 6, y: row + 14)
    }

    var body: some View {
        ZStack(alignment: .top) {
            VStack(spacing: 0) {
                Shot(scene: .sea, still: still).frame(height: 136)
                VStack(spacing: 6) {
                    track(L("Voices", "الكلام"), .voice, 1, (tour.mode ?? .music).color)
                    track(L("Background", "الخلفية"), .background, tour.mode == .strict ? 0 : tour.mode == .custom ? 0.45 : 1, TourArt.background)
                    track(L("Music", "الموسيقى"), .music, tour.mode == nil ? 1 : 0, TourArt.music)
                }.padding(.horizontal, 18).padding(.top, 14)
                Spacer(minLength: 0)
            }
            HStack(spacing: 0) {
                ForEach(Self.modes, id: \.self) { mode in choice(mode) }
            }
            .padding(4).background(.white.opacity(0.09), in: .rect(cornerRadius: 22, style: .continuous)).frame(width: wide - 20, height: 78)
            .scaleEffect(tour.panel ? 1 : 0.5, anchor: UnitPoint(x: 0.5, y: 1.7)).opacity(tour.panel ? 1 : 0).position(x: wide / 2, y: Self.row)
            HStack {
                Image(systemName: "chevron.backward"); Spacer(); Image(systemName: "square.grid.2x2")
            }
            .font(.system(size: 18, weight: .medium)).padding(.horizontal, 26).frame(width: 236, height: 54).background(.white.opacity(0.11), in: .capsule).position(x: wide / 2, y: Self.bar).accessibilityHidden(true)
        }
        .frame(height: TourSpace.high).background(Color(uiColor: Theme.rgb(0x101216))).clipShape(.rect(cornerRadius: 26, style: .continuous))
    }

    private func track(_ name: String, _ kind: TourTrack.Kind, _ level: Double, _ color: Color) -> some View {
        HStack(spacing: 12) {
            Text(name).font(.system(size: 14, weight: .medium)).lineLimit(1).minimumScaleFactor(0.8).foregroundStyle(.white.opacity(level > 0 ? 0.9 : 0.4)).frame(width: 88, alignment: .leading)
            TourTrack(kind: kind, level: level, color: color, still: still)
        }.frame(height: 34).accessibilityHidden(true)
    }
    private func choice(_ mode: PageFilter.Mode?) -> some View {
        let chosen = mode == tour.mode, tint = mode?.color ?? .white
        return Button { tour.tried = true; withAnimation(.smooth(duration: 0.35)) { tour.finger = nil; tour.mode = mode } } label: {
            VStack(spacing: 6) {
                if let mode { ModeIcon(mode: mode, size: 20) } else { Image(systemName: "power").font(.system(size: 17, weight: .medium)).frame(height: 20) }
                Text(mode?.title ?? L("Off", "إيقاف")).font(.system(size: 12, weight: .semibold)).multilineTextAlignment(.center).lineLimit(2).minimumScaleFactor(0.75)
            }
            .foregroundStyle(chosen ? tint : .white.opacity(0.85)).frame(maxWidth: .infinity, maxHeight: .infinity)
            .background { if chosen { RoundedRectangle(cornerRadius: 18, style: .continuous).fill(tint.opacity(0.2)).matchedGeometryEffect(id: "chosen", in: place) } }.contentShape(.rect)
        }
        .buttonStyle(.plain).disabled(!tour.panel).accessibilityAddTraits(chosen ? .isSelected : []).accessibilityIdentifier("tour-mode-\(mode.map { "\($0)" } ?? "off")")
        .sensoryFeedback(.selection, trigger: chosen) { _, _ in tour.tried }
    }
}

private struct TourFinger: View {
    let pressed: Bool
    var body: some View {
        Circle().fill(.white.opacity(pressed ? 0.5 : 0.3)).overlay { Circle().strokeBorder(.white.opacity(0.75), lineWidth: 1) }.frame(width: 38, height: 38).scaleEffect(pressed ? 0.8 : 1)
            .shadow(color: .black.opacity(0.3), radius: 6, y: 3).allowsHitTesting(false).accessibilityHidden(true)
    }
}

/// A page full of videos and ads. The ads break, and the videos move together.
private struct TourAds: View {
    private enum Item: Hashable { case ad(Int), film(Int) }
    private static let order: [Item] = [.ad(0), .film(0), .ad(1), .film(1), .ad(2), .film(2), .film(3)], ad: CGFloat = 88, film: CGFloat = 132, gap: CGFloat = 12
    let tour: Tour, wide: CGFloat, still: Bool
    @State private var pictures: [Int: UIImage] = [:]
    @State private var broken: [Int: (Date, CGRect)] = [:]
    @Environment(\.displayScale) private var scale

    var body: some View {
            VStack(spacing: Self.gap) {
                ForEach(Self.order, id: \.self) { item in
                    switch item {
                    case .ad(let i): if !tour.gone.contains(i) { TourAd(i: i).frame(width: wide, height: Self.ad).modifier(Shake(amount: tour.shaking == i ? 1 : 0)).transition(.identity) }
                    case .film(let i): video(i)
                    }
                }
            }
            .frame(width: wide, height: TourSpace.high, alignment: .top).clipped()
            .mask { LinearGradient(stops: [.init(color: .black, location: 0), .init(color: .black, location: 0.72), .init(color: .clear, location: 0.98)], startPoint: .top, endPoint: .bottom) }
        // They fall over the edge of the page, and must not make it larger.
        .overlay(alignment: .top) {
            ForEach(broken.keys.sorted(), id: \.self) { i in
                if let (start, rect) = broken[i], let picture = pictures[i] { TourShards(picture: picture, start: start, rect: rect.offsetBy(dx: 60, dy: 60)).id(start).frame(width: wide + 120, height: TourSpace.high + 260).offset(y: -60) }
            }
        }
        .onAppear {
            guard !still else { return }
            for i in 0..<3 { let render = ImageRenderer(content: TourAd(i: i).frame(width: wide, height: Self.ad)); render.scale = scale; pictures[i] = render.uiImage }
        }
        .onChange(of: tour.gone) { old, new in
            guard !still else { return }
            for i in new.subtracting(old) { broken[i] = (.now, rect(of: i, without: old)) }
        }
    }
    /// Where an ad was while the ads in `gone` had left already.
    private func rect(of ad: Int, without gone: Set<Int>) -> CGRect {
        var y: CGFloat = 0
        for item in Self.order {
            switch item {
            case .ad(let i): if i == ad { return CGRect(x: 0, y: y, width: wide, height: Self.ad) }; if !gone.contains(i) { y += Self.ad + Self.gap }
            case .film: y += Self.film + Self.gap
            }
        }
        return .zero
    }
    private func video(_ i: Int) -> some View {
        let names = [(L("Quiet mornings", "صباح هادئ"), "12:04"), (L("A day at sea", "يوم في البحر"), "8:31"), (L("Desert nights", "ليالي الصحراء"), "21:17"), (L("Into the woods", "إلى الغابة"), "15:40")]
        return Shot(scene: TourFilm.Scene(rawValue: i) ?? .valley, still: still).frame(width: wide, height: Self.film)
            .overlay(alignment: .bottom) {
                HStack { Text(names[i].0).font(.system(size: 15, weight: .semibold)); Spacer(); Text(names[i].1).font(.system(size: 13, weight: .medium)).monospacedDigit() }
                    .padding(.horizontal, 16).padding(.bottom, 12).padding(.top, 34).background { LinearGradient(colors: [.clear, .black.opacity(0.5)], startPoint: .top, endPoint: .bottom) }
            }
            .clipShape(.rect(cornerRadius: 22, style: .continuous))
    }
}

/// An ad trembles before it breaks.
private struct Shake: ViewModifier, Animatable {
    var amount: Double
    var animatableData: Double { get { amount } set { amount = newValue } }
    func body(content: Content) -> some View { content.rotationEffect(.degrees(sin(amount * .pi * 7) * amount * 1.3)).scaleEffect(1 + amount * 0.025) }
}

private struct TourAd: View {
    let i: Int
    var body: some View {
        let (title, text, back, ink) = [
            (L("90% off today", "خصم ٩٠٪ اليوم"), L("Buy before it ends", "اشترِ قبل أن ينتهي"), 0xF5C542, 0x2B1D00),
            (L("You won!!!", "لقد ربحت!!!"), L("Tap here to claim it", "اضغط هنا لاستلامها"), 0xE8503A, 0xFFF4EC),
            (L("Install now", "ثبّت الآن"), L("Best game of the year", "أفضل لعبة هذا العام"), 0x9BD65B, 0x12290A)][i]
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                Text(title).font(.system(size: 23, weight: .heavy))
                Text(text).font(.system(size: 14, weight: .medium)).opacity(0.8)
            }.lineLimit(1).minimumScaleFactor(0.7)
            Spacer(minLength: 0)
            Text(L("Ad", "إعلان")).font(.system(size: 12, weight: .bold)).padding(.horizontal, 7).padding(.vertical, 4).overlay { RoundedRectangle(cornerRadius: 5).strokeBorder(lineWidth: 1.2) }
        }
        .foregroundStyle(Color(uiColor: Theme.rgb(ink))).padding(.horizontal, 18).frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(uiColor: Theme.rgb(back)), in: .rect(cornerRadius: 22, style: .continuous))
        .environment(\.layoutDirection, arabic ? .rightToLeft : .leftToRight)
    }
}

/// The apps come up one after the other and take their places.
private struct TourApps: View {
    static let offers = Sites.first + Sites.known.filter { app in !Sites.first.contains { $0.known == app.known } }
    let tour: Tour, wide: CGFloat
    var body: some View {
        let column = (wide - 20) / 4
        LazyVGrid(columns: Array(repeating: GridItem(.fixed(column), spacing: 0, alignment: .top), count: 4), spacing: 20) {
            ForEach(Array(Self.offers.enumerated()), id: \.element.known) { i, app in
                let there = i < tour.landed
                AppPick(app: app, tour: tour).scaleEffect(there ? 1 : 0.7).opacity(there ? 1 : 0).offset(y: there ? 0 : 36)
            }
        }
        .padding(.vertical, 22).padding(.horizontal, 10).background(.white.opacity(0.08), in: .rect(cornerRadius: 34, style: .continuous)).frame(height: TourSpace.high)
    }
}

/// An app that can be picked with a tap. A check mark says that it will be on Home.
private struct AppPick: View {
    let app: Site, tour: Tour
    var body: some View {
        let name = app.known ?? "", there = tour.has(app), picked = there || tour.picked.contains(name)
        Button { withAnimation(.snappy) { if picked { tour.picked.remove(name) } else { tour.picked.insert(name) } } } label: {
            VStack(spacing: 8) {
                AppLogo(site: app, side: 60).saturation(picked ? 1 : 0.2).opacity(picked ? 1 : 0.5)
                    .overlay(alignment: .bottomTrailing) {
                        Image(systemName: picked ? "checkmark.circle.fill" : "plus.circle.fill").font(.system(size: 22)).symbolRenderingMode(.palette)
                            .foregroundStyle(picked ? Color.ink : .white, picked ? Color.sukut : Color(white: 0.34)).contentTransition(.symbolEffect(.replace)).offset(x: 7, y: 7)
                    }
                Text(app.name).font(.footnote.weight(.medium)).foregroundStyle(.white.opacity(picked ? 1 : 0.65)).multilineTextAlignment(.center)
            }.frame(maxWidth: .infinity).contentShape(.rect)
        }
        .buttonStyle(PressStyle()).disabled(there).sensoryFeedback(.selection, trigger: picked)
        .accessibilityElement(children: .ignore).accessibilityLabel(app.name).accessibilityAddTraits(picked ? [.isButton, .isSelected] : .isButton)
        .accessibilityValue(there ? L("On Home already", "موجود في الرئيسية") : "").accessibilityIdentifier("tour-app-" + name)
    }
}
