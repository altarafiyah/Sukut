import AVKit
import SwiftUI

final class VideoController: UIHostingController<PlayerScreen> {
    typealias Source = VideoModel.Source
    let model: VideoModel
    var video: SukutVideo { model.video }
    var problem: String? { model.problem }

    init(source: Source) {
        model = VideoModel(source: source)
        super.init(rootView: PlayerScreen(model: model))
        modalPresentationStyle = .fullScreen
        rootView.close = { [weak self] in self?.leave() }
        rootView.showSukut = { [weak self] in self?.showSukut() }
        rootView.offerCopy = { [weak self] in self?.withoutPanel { self?.offer() } }
        rootView.save = { [weak self] in self?.withoutPanel { self?.save() } }
        model.onSaved = { [weak self] in self?.offer() }
    }
    @MainActor required dynamic init?(coder: NSCoder) { nil }
    override var preferredStatusBarStyle: UIStatusBarStyle { .lightContent }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        model.load()
    }

    override func viewDidDisappear(_ animated: Bool) {
        super.viewDidDisappear(animated)
        if isBeingDismissed { model.close() }
    }

    func showSukut() {
        guard presentedViewController == nil, model.problem == nil else { return }
        let sheet = PanelController(SukutPanel(sukut: .shared, sound: { [model] in model.state }, work: { [model] in model.video.workPer20ms }))
        sheet.overrideUserInterfaceStyle = .dark
        present(sheet, animated: false)
    }

    /// The open control closes before anything else appears.
    private func withoutPanel(_ next: @escaping () -> Void) {
        guard let panel = presentedViewController as? PanelController else { return next() }
        panel.dismiss(animated: false, completion: next)
    }
    private func leave() {
        if presentedViewController is PanelController { return withoutPanel { [weak self] in self?.leave() } }
        guard presentedViewController == nil else { return }
        guard model.saving != nil else {
            guard model.copy != nil else { return dismiss(animated: true) }
            return ask(L("Close without saving the copy?", "هل تريد الإغلاق دون حفظ النسخة؟"), L("Delete and close", "حذف وإغلاق")) { [weak self] in self?.dismiss(animated: true) }
        }
        let alert = UIAlertController(title: L("Stop saving the copy?", "هل تريد إيقاف حفظ النسخة؟"),
                                      message: L("The copy will be deleted. Your original will stay as it is.", "ستُحذف النسخة ويبقى الملف الأصلي كما هو."), preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: L("Keep saving", "متابعة الحفظ"), style: .cancel))
        alert.addAction(UIAlertAction(title: L("Stop and close", "إيقاف وإغلاق"), style: .destructive) { [weak self] _ in
            self?.model.cancelSave()
            self?.dismiss(animated: true)
        })
        present(alert, animated: true)
    }

    /// Before a finished copy that was not saved is deleted.
    private func ask(_ title: String, _ delete: String, _ action: @escaping () -> Void) {
        let alert = UIAlertController(title: title, message: L("The copy will be deleted. Your original will stay as it is.", "ستُحذف النسخة ويبقى الملف الأصلي كما هو."), preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: L("Save or share the copy", "حفظ النسخة أو مشاركتها"), style: .default) { [weak self] _ in DispatchQueue.main.async { self?.offer() } })
        alert.addAction(UIAlertAction(title: delete, style: .destructive) { _ in action() })
        alert.addAction(UIAlertAction(title: L("Cancel", "إلغاء"), style: .cancel))
        present(alert, animated: true)
    }
    /// The sound was changed since the last copy.
    private func save() {
        guard model.copy != nil else { return model.save() }
        ask(L("Replace the copy you haven’t saved?", "هل تريد استبدال نسخة لم تحفظها؟"), L("Replace", "استبدال")) { [weak self] in self?.model.save() }
    }

    /// If a sheet, full screen or another app is in front, leave the finished copy on the share button.
    private func offer() {
        guard let place = model.copy, presentedViewController == nil, !isBeingDismissed,
              view.window?.windowScene?.activationState == .foregroundActive else { return }
        let sheet = UIActivityViewController(activityItems: [place], applicationActivities: nil)
        sheet.popoverPresentationController?.sourceView = view
        sheet.completionWithItemsHandler = { [weak model] type, done, _, error in model?.shared(type, done: done, error: error) }
        present(sheet, animated: true)
    }
}

/// Changing the layout keeps the same AVPlayerViewController, including its transport controls and PiP.
struct PlayerScreen: View {
    @Environment(\.verticalSizeClass) private var height
    let model: VideoModel
    var close: () -> Void = {}, showSukut: () -> Void = {}, offerCopy: () -> Void = {}, save: () -> Void = {}
    private var sideways: Bool { height == .compact }
    private var sounds: Bool { model.ready && model.problem == nil }

    var body: some View {
        let layout = sideways ? AnyLayout(HStackLayout(spacing: 8)) : AnyLayout(VStackLayout(spacing: 8))
        layout {
            if !sideways { HStack { closeButton; Spacer(); saveButton(short: false) }.padding(.horizontal, 16).padding(.top, 6) }
            picture
            if sideways {
                VStack(spacing: 14) {
                    closeButton
                    Spacer(minLength: 0)
                    saveButton(short: true)
                    if sounds { sukutButton }
                }.padding(.vertical, 14).padding(.trailing, 6)
            } else {
                HStack(spacing: 14) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(isolated(model.title)).font(.headline).lineLimit(1).truncationMode(.middle)
                        if sounds { Text(detail).font(.footnote).foregroundStyle(model.state.staysMuted ? Color.caution : .detail).accessibilityIdentifier("player-sound") }
                    }.frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
                    if sounds { sukutButton }
                }.padding(.horizontal, 20).padding(.bottom, 10)
            }
        }
        .background(Color.black.ignoresSafeArea()).foregroundStyle(.white).environment(\.colorScheme, .dark)
        .alert(L("The copy was not saved", "لم تُحفظ النسخة"), isPresented: Binding(get: { model.saveProblem != nil }, set: { if !$0 { model.forgetSaveProblem() } })) {
            Button(L("OK", "حسنًا")) {}
        } message: { Text(model.saveProblem ?? "") }
    }

    @ViewBuilder private var picture: some View {
        ZStack {
            if let problem = model.problem {
                ScrollView {
                    VStack(spacing: 16) {
                        Image(systemName: "exclamationmark.triangle").font(.largeTitle).foregroundStyle(Color.caution).accessibilityHidden(true)
                        Text(problem).accessibilityIdentifier("player-problem")
                    }.multilineTextAlignment(.center).padding(24).frame(maxWidth: .infinity)
                }.defaultScrollAnchor(.center, for: .alignment).scrollBounceBehavior(.basedOnSize)
            } else if model.ready {
                PlayerSurface(player: model.video.player)
            } else {
                VStack(spacing: 14) {
                    if let part = model.fetching {
                        ProgressView(value: part).frame(maxWidth: 200)
                        Text(L("Loading from iCloud…", "جارٍ التحميل من iCloud…") + " " + percent(part))
                    } else {
                        ProgressView()
                        Text(L("Opening…", "جارٍ الفتح…"))
                    }
                }.font(.subheadline).multilineTextAlignment(.center).padding().foregroundStyle(Color.detail).tint(.sukut)
            }
        }.frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    private func percent(_ value: Double) -> String {
        isolated(value.formatted(.percent.precision(.fractionLength(0))))
    }

    private var closeButton: some View {
        Button(action: close) { Image(systemName: "xmark").font(.system(size: 17, weight: .semibold)).frame(width: 44, height: 44).contentShape(.circle) }
            .buttonStyle(.plain).glassEffect(.regular.interactive(), in: .circle)
            .accessibilityLabel(L("Close video", "إغلاق الفيديو")).accessibilityIdentifier("close-player")
    }

    @ViewBuilder private func saveButton(short: Bool) -> some View {
        if let part = model.saving {
            Button { model.cancelSave() } label: {
                ZStack {
                    Circle().stroke(.white.opacity(0.25), lineWidth: 3)
                    Circle().trim(from: 0, to: max(0.02, part)).stroke(Color.sukut, style: StrokeStyle(lineWidth: 3, lineCap: .round)).rotationEffect(.degrees(-90))
                    Image(systemName: "stop.fill").font(.system(size: 11))
                }.frame(width: 26, height: 26).frame(width: 44, height: 44).contentShape(.circle)
            }
            .buttonStyle(.plain).glassEffect(.regular.interactive(), in: .circle).disabled(model.cancelling)
            .accessibilityLabel(L("Cancel saving", "إلغاء الحفظ")).accessibilityValue(percent(part)).accessibilityIdentifier("cancel-copy")
        } else if model.copyFits {
            pill("square.and.arrow.up", L("Share copy", "مشاركة النسخة"), short: short, action: offerCopy).accessibilityLabel(L("Save or share the copy", "حفظ النسخة أو مشاركتها")).accessibilityIdentifier("share-copy")
        } else if model.canSave {
            pill("square.and.arrow.down", L("Save a copy", "حفظ نسخة"), short: short, action: save).accessibilityLabel(L("Save filtered copy", "حفظ نسخة مُرشّحة")).accessibilityIdentifier("save-copy")
        }
    }
    private func pill(_ symbol: String, _ title: String, short: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 8) {
                Image(systemName: symbol).font(.system(size: 16, weight: .semibold))
                if !short { Text(title).font(.subheadline.weight(.semibold)).lineLimit(1) }
            }.padding(.horizontal, short ? 0 : 16).frame(minWidth: 44, minHeight: 44).contentShape(.capsule)
        }.buttonStyle(.plain).glassEffect(.regular.interactive(), in: .capsule).dynamicTypeSize(...DynamicTypeSize.accessibility1)
    }

    /// What is heard, or how far the copy is.
    private var detail: String {
        if model.cancelling { return L("Cancelling…", "جارٍ الإلغاء…") }
        if let part = model.saving { return L("Preparing copy…", "جارٍ إعداد النسخة…") + " " + percent(part) }
        if model.copyFits { return L("Copy ready to share", "النسخة جاهزة للمشاركة") }
        if model.completed { return L("Copy saved", "حُفظت النسخة") }
        switch model.state {
        case .off: return L("Original sound", "الصوت الأصلي")
        case .idle: return Sukut.shared.mode.title
        case .protected, .unfiltered: return model.state.title + L(", stays muted", "، يبقى مكتومًا")
        default: return model.state.title
        }
    }

    private var sukutButton: some View {
        SukutButton(state: model.state, width: 34, open: showSukut)
            .frame(width: 74, height: 52).contentShape(.capsule).glassEffect(.regular.interactive(), in: .capsule)
    }
}

private struct PlayerSurface: UIViewControllerRepresentable {
    let player: AVPlayer

    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let screen = AVPlayerViewController()
        screen.player = player
        screen.allowsPictureInPicturePlayback = true
        screen.canStartPictureInPictureAutomaticallyFromInline = true
        screen.delegate = context.coordinator
        return screen
    }
    func updateUIViewController(_ screen: AVPlayerViewController, context: Context) {}
    func makeCoordinator() -> Coordinator { Coordinator() }

    final class Coordinator: NSObject, AVPlayerViewControllerDelegate {
        func playerViewControllerShouldAutomaticallyDismissAtPictureInPictureStart(_ playerViewController: AVPlayerViewController) -> Bool { false }
        func playerViewController(_ playerViewController: AVPlayerViewController,
                                  restoreUserInterfaceForPictureInPictureStopWithCompletionHandler completionHandler: @escaping (Bool) -> Void) {
            completionHandler(playerViewController.viewIfLoaded?.window != nil)
        }
    }
}
