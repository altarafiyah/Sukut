import SwiftUI

struct AppIcon: Equatable {
    enum Mark: String, CaseIterable {
        case blue, pulse, soft, wave, wordmark, gold
        var title: String {
            switch self {
            case .blue: L("Seen · Wave", "موجة السين")
            case .pulse: L("Resonance", "رنين")
            case .soft: L("Silk", "حرير")
            case .wave: L("Ripple", "تموّج")
            case .wordmark: L("Orbit", "مدار")
            case .gold: L("Starlight", "ضوء النجمة")
            }
        }
    }
    enum Backdrop: String, CaseIterable {
        case black, graphite, navy, forest, teal, plum, burgundy, raspberry
        var title: String {
            switch self {
            case .black: L("Black", "أسود")
            case .graphite: L("Graphite", "رمادي فحمي")
            case .navy: L("Navy", "كحلي")
            case .forest: L("Forest green", "أخضر داكن")
            case .teal: L("Lagoon", "أزرق بحري")
            case .plum: L("Plum", "بنفسجي داكن")
            case .burgundy: L("Burgundy", "عنّابي")
            case .raspberry: L("Mulberry", "توتي")
            }
        }
        var color: Color {
            let hex = switch self {
            case .black: 0x000000
            case .graphite: 0x2B2E33
            case .navy: 0x0E2238
            case .forest: 0x0F3B2E
            case .teal: 0x063C48
            case .plum: 0x2E1A47
            case .burgundy: 0x4A1420
            case .raspberry: 0x431D3B
            }
            return Color(uiColor: Theme.rgb(hex))
        }
    }

    var mark: Mark = .blue
    var background: Backdrop = .black
    var title: String { mark.title + " · " + background.title }
    var alternateName: String? { self == AppIcon() ? nil : "\(mark.rawValue)-\(background.rawValue)" }

    @MainActor static var current: AppIcon {
        guard let name = UIApplication.shared.alternateIconName else { return AppIcon() }
        let parts = name.components(separatedBy: "-")
        guard parts.count == 2, let mark = Mark(rawValue: parts[0]), let color = Backdrop(rawValue: parts[1]) else { return AppIcon() }
        return AppIcon(mark: mark, background: color)
    }

    func preview(size: CGFloat) -> some View {
        let mask = RoundedRectangle(cornerRadius: size * 0.225, style: .continuous)
        return Image("Mark-" + mark.rawValue)
            .resizable().frame(width: size, height: size)
            .background(background.color, in: mask)
            .overlay { mask.strokeBorder(.white.opacity(0.22), lineWidth: 0.75) }
            .accessibilityHidden(true)
    }
}

struct IconChooser: View {
    @State private var icon = AppIcon.current
    @Environment(\.dynamicTypeSize) private var type
    @Environment(\.scenePhase) private var scene
    @State private var changing = false
    @State private var failed = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                HStack(spacing: 16) {
                    icon.preview(size: 72)
                    Text(icon.title).font(.headline)
                    if changing { ProgressView().accessibilityLabel(L("Changing icon…", "جارٍ تغيير الأيقونة…")) }
                }
                if !UIApplication.shared.supportsAlternateIcons {
                    Text(L("You can’t change the app icon on this iPhone.", "لا يمكنك تغيير أيقونة التطبيق على هذا الـ iPhone."))
                }
                VStack(alignment: .leading, spacing: 10) {
                    SectionTitle(L("Design", "التصميم"))
                    LazyVGrid(columns: columns(3), spacing: 10) {
                        ForEach(AppIcon.Mark.allCases, id: \.self) { mark in
                            let choice = AppIcon(mark: mark, background: icon.background)
                            option(choice, mark.title, id: "design-" + mark.rawValue) { choice.preview(size: 60) }
                        }
                    }
                }
                VStack(alignment: .leading, spacing: 10) {
                    SectionTitle(L("Background color", "لون الخلفية"))
                    LazyVGrid(columns: columns(4), spacing: 10) {
                        ForEach(AppIcon.Backdrop.allCases, id: \.self) { color in
                            let choice = AppIcon(mark: icon.mark, background: color)
                            option(choice, color.title, id: "color-" + color.rawValue) {
                                Circle().fill(color.color).frame(width: 42, height: 42)
                                    .overlay { Circle().strokeBorder(.white.opacity(0.4), lineWidth: 2) }
                                    .overlay {
                                        if choice == icon {
                                            Image(systemName: "checkmark").font(.system(size: 18, weight: .bold)).foregroundStyle(.white)
                                        }
                                    }
                                    .accessibilityHidden(true)
                            }
                        }
                    }
                }
                Text(L("Your Home Screen style can change how the icon looks.",
                       "قد يختلف مظهر الأيقونة بحسب نمط الشاشة الرئيسية."))
                    .font(.footnote).foregroundStyle(Color.detail)
            }
            .padding(Theme.margin).frame(maxWidth: 620).frame(maxWidth: .infinity)
            .disabled(changing || !UIApplication.shared.supportsAlternateIcons)
        }
        .background(Color.page)
        .navigationTitle(L("App icon", "أيقونة التطبيق"))
        .navigationBarTitleDisplayMode(.inline)
        .onChange(of: scene) { if scene == .active { icon = .current } }
        .alert(L("Couldn’t change the icon", "تعذّر تغيير الأيقونة"), isPresented: $failed) {
            Button(L("OK", "حسنًا")) {}
        } message: {
            Text(L("Try again in a moment.", "حاول مجددًا بعد قليل."))
        }
    }

    private func columns(_ count: Int) -> [GridItem] {
        let n = type.isAccessibilitySize ? 1 : type >= .xxLarge ? 2 : count
        return Array(repeating: GridItem(.flexible(), spacing: 8, alignment: .top), count: n)
    }

    private func option(_ choice: AppIcon, _ title: String, id: String, @ViewBuilder art: () -> some View) -> some View {
        let selected = choice == icon
        return Button {
            guard !selected, !changing else { return }
            changing = true
            Task {
                do { try await UIApplication.shared.setAlternateIconName(choice.alternateName) }
                catch { failed = true }
                icon = .current
                changing = false
            }
        } label: {
            Card(tint: .sukut, selected: selected, radius: Theme.small, padding: 0) {
                let layout = type.isAccessibilitySize ? AnyLayout(HStackLayout(spacing: 16)) : AnyLayout(VStackLayout(spacing: 8))
                layout {
                    art()
                    Text(title).font(.footnote.weight(.medium)).foregroundStyle(selected ? Color.sukut : .primary)
                        .multilineTextAlignment(type.isAccessibilitySize ? .leading : .center)
                        .lineLimit(type.isAccessibilitySize ? 1... : 2...)
                }
                .frame(maxWidth: .infinity, alignment: type.isAccessibilitySize ? .leading : .center)
                .padding(.vertical, 12).padding(.horizontal, type.isAccessibilitySize ? 16 : 3)
            }
        }
        .buttonStyle(PressStyle())
        .accessibilityLabel(title).accessibilityIdentifier(id)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}
