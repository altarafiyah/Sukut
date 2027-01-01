import SwiftUI

/// The letter س in the color of the mode. Off, it is gray and crossed out, so it never depends on color alone.
struct SukutMark: View {
    @Environment(\.accessibilityReduceMotion) private var still
    let state: SoundState, mode: PageFilter.Mode
    var width: CGFloat = 34

    var body: some View {
        let off = state == .off
        ZStack {
            Seen().frame(width: width)
            slash(width * 0.13).blendMode(.destinationOut)
            slash(width * 0.052)
        }
        .compositingGroup()
        .foregroundStyle(off ? Color.detail : state.staysMuted ? .caution : mode.color)
        .opacity(state == .waiting ? 0.55 : 1)
        .overlay(alignment: .bottomTrailing) {
            if state.staysMuted { Image(systemName: "speaker.slash.fill").font(.system(size: width * 0.34, weight: .bold)).foregroundStyle(Color.caution).offset(x: width * 0.42, y: width * 0.12) }
        }
        .animation(still ? nil : .snappy(duration: 0.4), value: off)
        .animation(.easeInOut(duration: 0.35), value: mode).animation(.easeInOut(duration: 0.35), value: state)
        .environment(\.layoutDirection, .leftToRight).accessibilityHidden(true)
    }
    private func slash(_ thick: CGFloat) -> some View {
        Capsule().frame(width: width * 1.12, height: thick).scaleEffect(x: state == .off ? 1 : 0, anchor: .center).rotationEffect(.degrees(-32))
    }
}

/// The س inside an app and over a video. A tap opens the modes, holding it turns Sukut off or on.
struct SukutButton: View {
    @Environment(\.accessibilityReduceMotion) private var still
    let state: SoundState
    var width: CGFloat = 34
    let open: () -> Void
    /// Says what holding has done.
    var switched: () -> Void = {}
    @State private var pressing = false

    var body: some View {
        let sukut = Sukut.shared
        SukutMark(state: state, mode: sukut.mode, width: width)
            .scaleEffect(pressing && !still ? 1.24 : 1).animation(.snappy(duration: 0.45), value: pressing)
            .frame(maxWidth: .infinity, maxHeight: .infinity).contentShape(.rect)
            .onTapGesture(perform: open)
            .onLongPressGesture(minimumDuration: 0.5, maximumDistance: 16) { sukut.isOn.toggle(); switched() } onPressingChanged: { pressing = $0 }
            .sensoryFeedback(.impact(weight: .medium), trigger: sukut.isOn)
            .accessibilityElement().accessibilityAddTraits(.isButton)
            .accessibilityLabel(L("Sukut controls", "أدوات سُكوت")).accessibilityValue(state == .off || state.staysMuted ? state.title : sukut.mode.title + L(", ", "، ") + state.title)
            .accessibilityHint(L("Opens the modes", "يفتح أوضاع الصوت"))
            .accessibilityAction(.default, open)
            .accessibilityAction(named: sukut.isOn ? L("Turn Sukut off", "إيقاف سُكوت") : L("Turn Sukut on", "تشغيل سُكوت")) { sukut.isOn.toggle(); switched() }
            .accessibilityIdentifier("sukut-button")
            .accessibilityShowsLargeContentViewer { Label { Text(L("Sukut", "سُكوت")) } icon: { Image(systemName: "waveform") } }
    }
}

/// Music Filter, Custom Mix and Strict, and in the Sukut control also Off. Custom Mix opens its background level below.
struct ModePicker: View {
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.accessibilityReduceMotion) private var still
    @Environment(\.colorSchemeContrast) private var contrast
    /// Nothing means Off.
    @Binding var mode: PageFilter.Mode?
    @Binding var background: Int
    var offers: [PageFilter.Mode?]
    @Namespace private var place

    /// For one file, without Off.
    init(mode: Binding<PageFilter.Mode>, background: Binding<Int>) {
        _mode = Binding { mode.wrappedValue } set: { if let new = $0 { mode.wrappedValue = new } }
        _background = background
        offers = PageFilter.Mode.allCases
    }
    init(sukut: Sukut) {
        _mode = Binding { sukut.isOn ? sukut.mode : nil } set: { sukut.choose($0) }
        _background = Binding { sukut.background } set: { sukut.background = $0 }
        offers = PageFilter.Mode.allCases + [nil]
    }

    var body: some View {
        VStack(spacing: 10) {
            let large = type.isAccessibilitySize
            let layout = large ? AnyLayout(VStackLayout(spacing: 4)) : AnyLayout(HStackLayout(spacing: 0))
            layout { ForEach(offers, id: \.self) { one in button(one, large: large) } }
                .fixedSize(horizontal: false, vertical: true)
                .padding(4).background(Color.fill, in: .rect(cornerRadius: 24, style: .continuous))
            if mode == .custom { BackgroundLevel(background: $background).transition(.opacity) }
        }
        .animation(still ? nil : .snappy(duration: 0.35), value: mode)
        .sensoryFeedback(.selection, trigger: mode)
        .accessibilityElement(children: .contain).accessibilityLabel(L("Audio mode", "وضع الصوت"))
    }

    private func button(_ one: PageFilter.Mode?, large: Bool) -> some View {
        let selected = one == mode, tint = one?.color ?? .detail
        return Button { mode = one } label: {
            let inner = large ? AnyLayout(HStackLayout(spacing: 16)) : AnyLayout(VStackLayout(spacing: 7))
            inner {
                if let one { ModeIcon(mode: one, size: large ? 34 : 22) } else { Image(systemName: "power").font(.system(size: large ? 28 : 19, weight: .medium)).frame(width: large ? 34 : 22, height: large ? 34 : 22) }
                Text(one?.title ?? L("Off", "إيقاف")).font(.footnote.weight(.semibold)).multilineTextAlignment(large ? .leading : .center).lineLimit(large ? 3 : 2).minimumScaleFactor(0.75)
            }
            .foregroundStyle(selected ? one == nil ? Color.primary : tint : .primary)
            .padding(.vertical, 12).padding(.horizontal, large ? 18 : 3)
            .frame(maxWidth: .infinity, minHeight: 74, maxHeight: large ? nil : .infinity, alignment: large ? .leading : .center)
            .background {
                if selected {
                    RoundedRectangle(cornerRadius: 20, style: .continuous).fill(tint.opacity(0.17))
                        .overlay { RoundedRectangle(cornerRadius: 20, style: .continuous).strokeBorder(tint.opacity(contrast == .increased ? 1 : 0.75), lineWidth: contrast == .increased ? 3 : 1.4) }
                        .matchedGeometryEffect(id: "chosen", in: place)
                }
            }
            .contentShape(.rect)
        }
        .buttonStyle(PressStyle())
        .accessibilityLabel(one?.title ?? L("Off", "إيقاف")).accessibilityHint(one?.detail ?? Sukut.offSummary).accessibilityAddTraits(selected ? .isSelected : [])
    }
}

/// Custom Mix's background, from −20 to +10 dB.
struct BackgroundLevel: View {
    @Binding var background: Int
    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 10) {
                Image(systemName: "wind").foregroundStyle(PageFilter.Mode.custom.color)
                Text(L("Background level", "مستوى الخلفية")).font(.subheadline.weight(.semibold))
                Spacer(minLength: 8)
                Text(decibels(background)).font(.subheadline.weight(.semibold)).monospacedDigit().foregroundStyle(PageFilter.Mode.custom.color)
                    .contentTransition(.numericText(value: Double(background)))
            }.accessibilityHidden(true)
            Slider(value: Binding(get: { Double(background) }, set: { background = Int($0.rounded()) }), in: -20...10, step: 1) { Text(L("Background level", "مستوى الخلفية")) }
                .tint(PageFilter.Mode.custom.color).frame(minHeight: 44)
                .accessibilityValue(spokenDecibels(background))
                .sensoryFeedback(.selection, trigger: background == 0)
        }
        .padding(.horizontal, 16).padding(.top, 13).padding(.bottom, 5)
        .background(Color.fill, in: .rect(cornerRadius: 22, style: .continuous))
    }
}
