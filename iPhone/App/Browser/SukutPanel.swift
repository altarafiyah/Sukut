import SwiftUI

/// The Sukut control over an app or a video: what you hear now, the mode with Off, and what can be done with the page.
struct SukutPanel: View {
    @Environment(\.dynamicTypeSize) private var type
    @Bindable var sukut: Sukut
    let sound: () -> SoundState, work: () -> Double
    var page: AppPage?
    weak var browser: BrowserController?
    var close: () -> Void = {}
    @State private var blocks = true

    var body: some View {
        let state = sound(), large = type.isAccessibilitySize
        VStack(spacing: 10) {
            if let page, let browser, page.hasPage { actions(page, browser) }
            VStack(alignment: .leading, spacing: 14) {
                header(state, large: large)
                ModePicker(sukut: sukut)
                if let page, page.hasPage { place(page) }
            }
            .padding(16).glassEffect(.regular, in: .rect(cornerRadius: 38, style: .continuous))
        }
        .onAppear { blocks = AdRules.shared.isBlocking(on: page?.url) }
        .frame(maxWidth: 440).padding(.horizontal, 14)
    }

    private func header(_ state: SoundState, large: Bool) -> some View {
        HStack(alignment: .top, spacing: 12) {
            if !large {
                ZStack {
                    Circle().fill((state == .off ? Color.detail : state.staysMuted ? .caution : sukut.mode.color).opacity(0.18))
                    if state == .filtering || state == .waiting { Pillars(mode: sukut.mode, background: sukut.background, state: state).foregroundStyle(sukut.mode.color).frame(width: 25, height: 22) } else { SukutMark(state: state, mode: sukut.mode, width: 25) }
                }.frame(width: 44, height: 44).accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(state.title).font(.headline)
                Text(state.detail(sukut)).font(.subheadline).foregroundStyle(Color.glassDetail)
                #if DEBUG
                // Development only: how hard the engine works. It must stay well below 20 ms.
                if Showcase.value("work") != nil { TimelineView(.periodic(from: .now, by: 1)) { _ in Text(isolated(String(format: "%.1f / 20 ms", work()))).font(.caption.monospacedDigit()).foregroundStyle(Color.glassDetail) } }
                #endif
            }.fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, minHeight: 44, alignment: .leading).accessibilityElement(children: .combine).accessibilityIdentifier("sound-state")
            if !large { Button(action: close) { Image(systemName: "xmark").font(.system(size: 14, weight: .semibold)).frame(width: 32, height: 32).background(Color.fill, in: .circle).frame(width: 44, height: 44).contentShape(.rect) }
                .buttonStyle(.plain).accessibilityLabel(L("Close", "إغلاق")).accessibilityIdentifier("close-panel") }
        }
    }

    /// There is no address field, so the panel says which website this is and whether the connection is safe.
    private func place(_ page: AppPage) -> some View {
        HStack(spacing: 6) {
            Image(systemName: page.isSecure ? "lock.fill" : "exclamationmark.triangle.fill").font(.caption2).foregroundStyle(page.isSecure ? Color.glassDetail : .caution).accessibilityHidden(true)
            Text(page.isSecure ? isolated(page.host) : isolated(page.host) + L(", not secure", "، غير آمن")).font(.footnote).foregroundStyle(Color.glassDetail).lineLimit(2).truncationMode(.head)
        }.frame(maxWidth: .infinity).padding(.top, -2).accessibilityElement(children: .combine)
    }

    private func actions(_ page: AppPage, _ browser: BrowserController) -> some View {
        let layout = type.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
        return GlassEffectContainer(spacing: 4) {
            layout {
                pill("arrow.clockwise", L("Reload", "إعادة تحميل"), "reload") { browser.reload(); close() }
                pill("house", L("Main page", "الصفحة الأولى"), "main-page") { browser.openStart(); close() }
                pill("square.and.arrow.up", L("Share", "مشاركة"), "share") { browser.share() }
                pill(blocks ? "shield.fill" : "shield.slash", L("Block ads", "حجب الإعلانات"), "panel-ads", on: blocks) { blocks.toggle(); browser.setAdBlocking(blocks) }
                    .accessibilityAddTraits(.isToggle).accessibilityValue(blocks ? L("On", "مفعّل") : L("Off", "متوقّف"))
            }.fixedSize(horizontal: false, vertical: true)
        }
    }
    private func pill(_ symbol: String, _ title: String, _ id: String, on: Bool = false, _ action: @escaping () -> Void) -> some View {
        let large = type.isAccessibilitySize
        return Button(action: action) {
            let inner = large ? AnyLayout(HStackLayout(spacing: 14)) : AnyLayout(VStackLayout(spacing: 6))
            inner {
                Image(systemName: symbol).font(.system(size: 17, weight: .medium)).frame(height: 20).contentTransition(.symbolEffect(.replace))
                Text(title).font(.caption.weight(.semibold)).multilineTextAlignment(large ? .leading : .center).lineLimit(2).minimumScaleFactor(0.75)
            }
            .foregroundStyle(on ? Color.sukut : .primary).padding(.horizontal, large ? 18 : 4).padding(.vertical, 10)
            .frame(maxWidth: .infinity, minHeight: large ? 54 : 66, maxHeight: large ? nil : .infinity, alignment: large ? .leading : .center).contentShape(.rect)
        }
        .buttonStyle(.plain).glassEffect(.regular.interactive(), in: .rect(cornerRadius: 26, style: .continuous)).accessibilityIdentifier(id)
    }
}

/// Holds the panel at the bottom, above the app or the video, which goes on behind it.
/// It closes with its button, a tap beside it, a pull downwards or VoiceOver's escape gesture.
private struct PanelStage: View {
    @Environment(\.accessibilityReduceMotion) private var still
    @Bindable var model: PanelModel
    let panel: SukutPanel, close: () -> Void
    @Environment(\.dynamicTypeSize) private var type
    @State private var tall: CGFloat = 0
    @GestureState private var pull: CGFloat = 0

    var body: some View {
        GeometryReader { space in
            ZStack(alignment: .bottom) {
                Color.black.opacity(model.open ? 0.22 : 0).ignoresSafeArea().contentShape(.rect).onTapGesture(perform: close).accessibilityHidden(true)
                ScrollView {
                    panel.onGeometryChange(for: CGFloat.self) { $0.size.height } action: { tall = $0 }.frame(maxWidth: .infinity)
                }
                .scrollBounceBehavior(.basedOnSize).scrollClipDisabled()
                .safeAreaInset(edge: .bottom, spacing: 0) { if type.isAccessibilitySize { stay } }
                .frame(height: min(tall + (type.isAccessibilitySize ? closing : 0), space.size.height - 8))
                .padding(.bottom, max(4, 16 - space.safeAreaInsets.bottom / 2))
                .offset(y: model.open ? max(0, pull) : still ? 0 : tall + 80).opacity(model.open ? 1 : still ? 0 : 1)
                .simultaneousGesture(DragGesture(minimumDistance: 14).updating($pull) { move, pull, _ in
                    if tall < space.size.height - 8, move.translation.height > abs(move.translation.width) { pull = move.translation.height }
                }.onEnded { move in
                    if tall < space.size.height - 8, move.translation.height > 80 || move.predictedEndTranslation.height > 220, move.translation.height > abs(move.translation.width) { close() }
                })
                .animation(.snappy(duration: 0.3), value: pull == 0)
            }
        }
        .animation(still ? .easeInOut(duration: 0.18) : .smooth(duration: 0.36), value: model.open)
        .accessibilityAction(.escape, close)
    }
    /// Large text makes the panel scroll. Close then stays at the bottom instead of scrolling away.
    private var stay: some View {
        Button(action: close) { Text(L("Close", "إغلاق")).font(.headline).foregroundStyle(Color.ink).frame(maxWidth: .infinity, minHeight: 56).background(Color.sukut, in: .capsule).contentShape(.capsule) }
            .buttonStyle(.plain).accessibilityIdentifier("close-panel").padding(.horizontal, 14).padding(.top, 10).frame(maxWidth: 468)
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { closing = $0 }
    }
    @State private var closing: CGFloat = 0
}
@MainActor @Observable final class PanelModel { var open = false }

final class PanelController: UIViewController {
    /// The page it describes. It closes when another page comes to the front.
    weak var shownPage: AppPage?
    private let model = PanelModel(), panel: SukutPanel
    init(_ panel: SukutPanel) {
        self.panel = panel
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .overFullScreen
        modalPresentationCapturesStatusBarAppearance = false
    }
    required init?(coder: NSCoder) { nil }
    override func viewDidLoad() {
        super.viewDidLoad()
        var panel = panel
        panel.close = { [weak self] in self?.close() }
        let host = UIHostingController(rootView: PanelStage(model: model, panel: panel, close: { [weak self] in self?.close() }))
        host.view.backgroundColor = .clear
        host.view.frame = view.bounds
        host.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        host.view.accessibilityViewIsModal = true
        addChild(host)
        view.addSubview(host.view)
        host.didMove(toParent: self)
    }
    override func viewDidAppear(_ animated: Bool) { super.viewDidAppear(animated); model.open = true }
    func close() {
        guard model.open else { return }
        model.open = false
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.32) { [weak self] in
            guard let self, self.presentedViewController == nil else { return }
            self.presentingViewController?.dismiss(animated: false)
        }
    }
}
