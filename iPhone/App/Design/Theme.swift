import SwiftUI

/// Sukut's colors and measures, the same as on Android.
enum Theme {
    static let radius: CGFloat = 26, small: CGFloat = 22, gap: CGFloat = 12, margin: CGFloat = 20

    static func rgb(_ hex: Int) -> UIColor {
        UIColor(red: CGFloat((hex >> 16) & 255) / 255, green: CGFloat((hex >> 8) & 255) / 255, blue: CGFloat(hex & 255) / 255, alpha: 1)
    }
    static func color(dark: Int, light: Int, strongDark: Int? = nil, strongLight: Int? = nil) -> UIColor {
        UIColor { traits in
            let strong = traits.accessibilityContrast == .high
            return traits.userInterfaceStyle == .dark ? rgb(strong ? strongDark ?? dark : dark) : rgb(strong ? strongLight ?? light : light)
        }
    }
    static let page = color(dark: 0x000000, light: 0xF2F3F5)
    static let accent = color(dark: 0x80DCFF, light: 0x17649B, strongLight: 0x0C4A78)
}

extension Color {
    static let page = Color(uiColor: Theme.page)
    static let card = Color(uiColor: Theme.color(dark: 0x191919, light: 0xFFFFFF))
    static let inset = Color(uiColor: Theme.color(dark: 0x2A2A2C, light: 0xE9EAEE))
    /// Behind choices on glass and on cards.
    static let fill = Color.primary.opacity(0.1)
    static let line = Color(uiColor: Theme.color(dark: 0x383838, light: 0xDDDDDD, strongDark: 0x9A9A9A, strongLight: 0x6A6A6A))
    /// Secondary text. At least 4.5:1 on cards and on the page.
    static let detail = Color(uiColor: Theme.color(dark: 0xBEBEC4, light: 0x57575E, strongDark: 0xE4E4E8, strongLight: 0x2E2E33))
    /// Secondary text on a glass sheet, where a colorful video or page shines through.
    static let glassDetail = Color(uiColor: Theme.color(dark: 0xE4E4E8, light: 0x2E2E33))
    static let sukut = Color(uiColor: Theme.accent)
    /// Symbols and text on top of the accent and mode colors.
    static let ink = Color(uiColor: Theme.color(dark: 0x071923, light: 0xFFFFFF))
    static let caution = Color(uiColor: Theme.color(dark: 0xFFC76B, light: 0x7A4E00))
    static let danger = Color(uiColor: Theme.color(dark: 0xFF6961, light: 0xD93A32))
}

extension PageFilter.Mode {
    var uiColor: UIColor {
        switch self {
        case .music: Theme.accent
        case .custom: Theme.color(dark: 0x96E8C1, light: 0x116747, strongLight: 0x0A4A32)
        case .strict: Theme.color(dark: 0xC5ACFF, light: 0x5F4B9E, strongLight: 0x43307F)
        }
    }
    var color: Color { Color(uiColor: uiColor) }
}

/// A solid rounded card. Glass is only for controls that float above content.
struct Card<Content: View>: View {
    @Environment(\.colorSchemeContrast) private var contrast
    var tint: Color?
    var selected = false
    var radius = Theme.radius
    var padding: CGFloat = 18
    @ViewBuilder var content: Content

    var body: some View {
        content.padding(padding)
            .background {
                RoundedRectangle(cornerRadius: radius, style: .continuous).fill(Color.card)
                    .overlay { if selected, let tint { RoundedRectangle(cornerRadius: radius, style: .continuous).fill(tint.opacity(0.17)) } }
            }
            .overlay {
                if selected || contrast == .increased {
                    RoundedRectangle(cornerRadius: radius, style: .continuous)
                        .strokeBorder(selected ? tint ?? .sukut : .line, lineWidth: selected ? (contrast == .increased ? 3 : 1.6) : 1)
                }
            }
            .contentShape(.rect(cornerRadius: radius, style: .continuous))
    }
}

/// Headings above groups.
struct SectionTitle: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View { Text(text).font(.headline).padding(.horizontal, 6).accessibilityAddTraits(.isHeader) }
}

/// The large title of Home, Files and Settings, with room for a button beside it.
struct PageTitle<Buttons: View>: View {
    let text: String
    @ViewBuilder var buttons: Buttons
    init(_ text: String, @ViewBuilder buttons: () -> Buttons = { EmptyView() }) { self.text = text; self.buttons = buttons() }
    var body: some View {
        HStack(spacing: 12) {
            Text(text).font(.largeTitle.bold()).lineLimit(2).minimumScaleFactor(0.6).accessibilityAddTraits(.isHeader)
            Spacer(minLength: 0)
            GlassEffectContainer(spacing: 8) { HStack(spacing: 10) { buttons } }
        }.frame(minHeight: 48).padding(.top, 8).padding(.bottom, 14)
    }
}

/// A round glass button with a symbol.
struct RoundButton: View {
    let symbol: String, label: String
    var action: () -> Void
    var body: some View {
        Button(action: action) { RoundLabel(symbol: symbol) }.buttonStyle(.plain).accessibilityLabel(label)
    }
}
struct RoundLabel: View {
    let symbol: String
    var body: some View {
        Image(systemName: symbol).font(.system(size: 17, weight: .semibold)).frame(width: 44, height: 44).contentShape(.circle).glassEffect(.regular.interactive(), in: .circle)
    }
}

/// Dims and shrinks a little while pressed. Used for cards that are buttons.
struct PressStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var still
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .opacity(configuration.isPressed ? 0.72 : 1)
            .scaleEffect(configuration.isPressed && !still ? 0.975 : 1)
            .animation(.easeOut(duration: 0.16), value: configuration.isPressed)
    }
}

/// The main button of a page: full width in the accent color.
struct MainButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(.headline).multilineTextAlignment(.center)
            .foregroundStyle(enabled ? Color.ink : .detail).padding(.vertical, 16).padding(.horizontal, 20).frame(maxWidth: .infinity, minHeight: 54)
            .background(enabled ? Color.sukut : .inset, in: .rect(cornerRadius: 27, style: .continuous))
            .opacity(configuration.isPressed ? 0.75 : 1)
    }
}

/// The quieter button below a main one.
struct SecondButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(.headline).multilineTextAlignment(.center)
            .foregroundStyle(enabled ? Color.primary : .detail).padding(.vertical, 13).padding(.horizontal, 20).frame(maxWidth: .infinity, minHeight: 50)
            .background(Color.inset, in: .rect(cornerRadius: 25, style: .continuous))
            .opacity(configuration.isPressed ? 0.7 : 1)
    }
}

extension Animation {
    /// For things a finger moves, and for pages and panels.
    static let thrown = Animation.spring(response: 0.5, dampingFraction: 0.62), page = Animation.smooth(duration: 0.4)
}

extension Color {
    /// The color for one appearance only. Glass turns light or dark with what lies under it, and would change
    /// the mark on a colored button without changing the button.
    func fixed(_ scheme: ColorScheme) -> Color {
        Color(uiColor: UIColor(self).resolvedColor(with: UITraitCollection(userInterfaceStyle: scheme == .dark ? .dark : .light)))
    }
}
