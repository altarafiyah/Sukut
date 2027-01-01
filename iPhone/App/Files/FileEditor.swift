import AVFoundation
import SwiftUI

/// One file: hear it before and after filtering, cut it, and choose what its copy becomes.
struct FileEditor: View {
    let item: FileItem, list: FileList
    weak var screen: FilesController?
    let drop: () -> Void
    @State private var preview: FilePreview?
    @State private var given = false
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.verticalSizeClass) private var height

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                if item.unreadable {
                    notice(item.problem)
                } else if let preview {
                    FilePlayer(preview: preview, item: item, low: height == .compact)
                    if item.state == .failed { notice(item.problem) }
                    if let problem = preview.problem, item.state != .failed {
                        notice(problem)
                        Button(L("Try again", "حاول مجددًا")) { Task { await preview.open() } }.buttonStyle(SecondButtonStyle()).accessibilityIdentifier("file-again")
                    }
                    Group {
                        VStack(alignment: .leading, spacing: 10) {
                            SectionTitle(L("Audio mode", "وضع الصوت"))
                            ModePicker(mode: Binding { item.choice.mode } set: { mode in preview.choose { $0.mode = mode } },
                                       background: Binding { item.choice.background } set: { level in preview.choose { $0.background = level } })
                        }
                        louder(preview)
                        if item.canTrim { TrimCard(preview: preview, item: item) }
                        if item.hasPicture { format(preview) }
                    }.disabled(item.busy).opacity(item.busy ? 0.55 : 1)
                    if list.items.filter({ $0.source != nil && !$0.unreadable }).count > 1 { forAll }
                }
            }
            .padding(.horizontal, Theme.margin).padding(.vertical, 10).frame(maxWidth: 620).frame(maxWidth: .infinity)
        }
        .background(Color.page).accessibilityIdentifier("file-editor")
        .navigationTitle(isolated(item.name)).navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItem(placement: .topBarTrailing) { Button(L("Remove from the list", "إزالة من القائمة"), systemImage: "trash", action: drop).accessibilityIdentifier("remove-file") } }
        .safeAreaInset(edge: .bottom) { if !item.unreadable { CopyBar(list: list, items: [item], share: { preview?.pause(); screen?.share($0) }) } }
        .onAppear {
            guard preview == nil else { return }
            let new = FilePreview(item)
            preview = new
            Task { await new.open() }
        }
        .onDisappear { preview?.close(); preview = nil }
        .onChange(of: item.choice) { given = false }
    }

    private func notice(_ text: String) -> some View {
        Card(padding: 16) {
            Label(text, systemImage: "exclamationmark.triangle").font(.subheadline.weight(.semibold)).foregroundStyle(Color.caution).frame(maxWidth: .infinity, alignment: .leading)
        }.accessibilityIdentifier("file-problem")
    }

    private func louder(_ preview: FilePreview) -> some View {
        Card(padding: 16) {
            VStack(alignment: .leading, spacing: 12) {
                Toggle(isOn: Binding { item.choice.louder } set: { on in preview.choose { $0.louder = on } }) {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(L("Audio amplification", "تضخيم الصوت")).font(.subheadline.weight(.semibold))
                        Text(L("Makes quiet recordings louder.", "يرفع صوت التسجيلات الخافتة.")).font(.footnote).foregroundStyle(Color.detail)
                    }
                }.tint(.sukut).accessibilityIdentifier("louder")
                if item.choice.louder {
                    HStack(spacing: 14) {
                        Slider(value: Binding { Double(item.choice.amplification) } set: { level in preview.choose { $0.boost = Int(level.rounded()) } }, in: 1...Double(FileChoice.mostBoost), step: 1) { Text(L("Audio amplification", "تضخيم الصوت")) }
                            .accessibilityValue(spokenDecibels(item.choice.amplification)).accessibilityIdentifier("louder-level")
                        Text(decibels(item.choice.amplification)).font(.subheadline.weight(.semibold)).monospacedDigit().foregroundStyle(Color.sukut).frame(minWidth: 58, alignment: .trailing).accessibilityHidden(true)
                    }
                }
            }
        }
    }

    private func format(_ preview: FilePreview) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            SectionTitle(L("Save as", "الحفظ بصيغة"))
            Picker(L("Save as", "الحفظ بصيغة"), selection: Binding { item.choice.soundOnly } set: { only in preview.choose { $0.soundOnly = only } }) {
                Text(L("Video", "مقطع مرئي")).tag(false)
                Text(L("Sound only", "الصوت فقط")).tag(true)
            }.pickerStyle(.segmented).accessibilityIdentifier("save-as")
        }
    }

    private var forAll: some View {
        Button {
            list.useForAll(item.choice)
            given = true
        } label: {
            Label(given ? L("All files have these settings", "طُبّقت على كل الملفات") : L("Use these settings for all", "تطبيقها على كل الملفات"), systemImage: given ? "checkmark" : "square.stack")
        }
        .buttonStyle(SecondButtonStyle()).disabled(given || list.saving).sensoryFeedback(.success, trigger: given) { $1 }.accessibilityIdentifier("use-for-all")
    }
}

/// The picture or the pillars, the playhead, and the choice between the original and the filtered sound.
private struct FilePlayer: View {
    let preview: FilePreview, item: FileItem
    let low: Bool
    @Environment(\.dynamicTypeSize) private var type

    var body: some View {
        VStack(spacing: 12) {
            stage
            HStack(spacing: 12) {
                Button(action: preview.togglePlay) {
                    Image(systemName: preview.playing ? "pause.fill" : "play.fill").font(.system(size: 21, weight: .medium)).foregroundStyle(Color.ink)
                        .frame(width: 52, height: 52).background(Color.sukut, in: .circle).contentShape(.circle)
                }.buttonStyle(PressStyle()).accessibilityLabel(preview.playing ? L("Pause", "إيقاف مؤقت") : L("Play", "تشغيل")).accessibilityIdentifier("file-play")
                TimeSlider(title: L("Position", "الموضع"), value: preview.position, range: item.start...max(item.start + 0.1, item.end), set: preview.seek) { preview.seek(preview.position + ($0 ? 5 : -5)) }
                    .environment(\.layoutDirection, .leftToRight)
                if !type.isAccessibilitySize {
                    Text(fileTime(preview.position) + " / " + fileTime(item.end)).font(.footnote).monospacedDigit().foregroundStyle(Color.detail).environment(\.layoutDirection, .leftToRight).accessibilityHidden(true)
                }
            }.environment(\.layoutDirection, .leftToRight).disabled(!preview.ready)
            Picker(L("Sound", "الصوت"), selection: Binding { preview.original } set: { preview.hear(original: $0) }) {
                Text(L("Original", "الأصل")).tag(true)
                Text(L("Filtered", "بعد الترشيح")).tag(false)
            }.pickerStyle(.segmented).disabled(!preview.ready || preview.sound == .unfiltered).accessibilityIdentifier("compare")
            Text(said).font(.footnote).foregroundStyle(preview.sound == .unfiltered ? Color.caution : .detail).frame(maxWidth: .infinity).multilineTextAlignment(.center)
                .accessibilityIdentifier("file-sound")
        }
    }

    private var said: String {
        if preview.problem != nil { return "" }
        if let part = item.fetching { return L("Loading from iCloud… ", "جارٍ التحميل من iCloud… ") + percent(part) }
        switch preview.sound {
        case .unfiltered: return L("Sukut can’t filter this sound, so it stays muted.", "لا يستطيع سُكوت ترشيح هذا الصوت، فيبقى مكتومًا.")
        case .off: return preview.playing ? L("You hear the original sound", "تسمع الصوت الأصلي") : L("Play to hear the original", "شغّله لسماع الصوت الأصلي")
        case .filtering: return SoundState.filtering.title
        case .idle: return L("Play to hear the filtered sound", "شغّله لسماع الصوت بعد الترشيح")
        default: return SoundState.waiting.title
        }
    }

    private var stage: some View {
        Button(action: preview.togglePlay) {
            ZStack {
                if item.hasPicture { Color.black } else { Color.card }
                if !preview.ready {
                    if let picture = item.picture { Image(uiImage: picture).resizable().scaledToFit().opacity(0.4) }
                    if preview.problem == nil { ProgressView().controlSize(.large) } else { Image(systemName: "exclamationmark.triangle").font(.title).foregroundStyle(Color.detail) }
                } else if item.hasPicture {
                    FilePicture(player: preview.player)
                } else {
                    Pillars(mode: item.choice.mode, background: item.choice.background, state: preview.original ? .off : preview.sound).frame(width: 96, height: 84).foregroundStyle(preview.original ? Color.detail : item.choice.mode.color)
                }
            }
            .frame(maxWidth: .infinity).frame(height: low ? 150 : item.hasPicture ? 230 : 150)
            .clipShape(.rect(cornerRadius: Theme.small, style: .continuous)).contentShape(.rect)
        }.buttonStyle(.plain).disabled(!preview.ready).accessibilityHidden(true)
    }
}

private struct FilePicture: UIViewRepresentable {
    final class Screen: UIView {
        override class var layerClass: AnyClass { AVPlayerLayer.self }
    }
    let player: AVPlayer
    func makeUIView(context: Context) -> Screen { let view = Screen(); (view.layer as? AVPlayerLayer)?.player = player; view.isUserInteractionEnabled = false; return view }
    func updateUIView(_ view: Screen, context: Context) { if let layer = view.layer as? AVPlayerLayer, layer.player !== player { layer.player = player } }
}

private struct TrimCard: View {
    let preview: FilePreview, item: FileItem
    var body: some View {
        Card(padding: 16) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text(L("Trim", "قص")).font(.subheadline.weight(.semibold))
                    Spacer(minLength: 8)
                    if item.whole { Text(L("Whole recording", "التسجيل كاملًا")).font(.subheadline).foregroundStyle(Color.detail) } else {
                        Button(L("Whole recording", "التسجيل كاملًا")) { preview.trim(start: 0, end: item.length) }.font(.subheadline.weight(.semibold)).foregroundStyle(Color.sukut)
                            .frame(minHeight: 44).contentShape(.rect).padding(.vertical, -12).buttonStyle(PressStyle()).accessibilityIdentifier("trim-whole")
                    }
                }
                line(L("Start", "البداية"), item.start, "trim-start") { preview.trim(start: min($0, item.end - 1), end: item.end) } step: { preview.stepStart(forward: $0) }
                line(L("End", "النهاية"), item.end, "trim-end") { preview.trim(start: item.start, end: max($0, item.start + 1)) } step: { preview.trim(start: item.start, end: $0 ? floor(item.end) + 1 : ceil(item.end) - 1) }
                if item.savesVideo {
                    Text(L("The start moves to the nearest earlier point where the picture can be cut.", "تنتقل البداية إلى أقرب نقطة سابقة يمكن قص الصورة عندها.")).font(.footnote).foregroundStyle(Color.detail)
                }
            }
        }.disabled(!preview.ready)
    }
    private func line(_ title: String, _ value: Double, _ id: String, set: @escaping (Double) -> Void, step: @escaping (Bool) -> Void) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack {
                Text(title).font(.footnote).foregroundStyle(Color.detail)
                Spacer(minLength: 8)
                Text(fileTime(value, exact: true)).font(.footnote.weight(.semibold)).monospacedDigit().foregroundStyle(Color.sukut)
            }.accessibilityHidden(true)
            TimeSlider(title: title, value: value, range: 0...item.length, whole: true, set: set, step: step).environment(\.layoutDirection, .leftToRight).accessibilityIdentifier(id)
        }
    }
}

/// Time runs from left to right in both languages, as in Apple's own players.
private struct TimeSlider: View {
    let title: String, value: Double, range: ClosedRange<Double>
    /// Whole seconds, and the very end, which is seldom one.
    var whole = false
    let set: (Double) -> Void, step: (Bool) -> Void
    var body: some View {
        Slider(value: Binding { min(max(value, range.lowerBound), range.upperBound) } set: { place in
            set(!whole ? place : place > range.upperBound - 0.25 ? range.upperBound : min(range.upperBound, place.rounded()))
        }, in: range) { Text(title) }
            .accessibilityValue(spokenTime(value)).accessibilityAdjustableAction { step($0 == .increment) }
    }
}
