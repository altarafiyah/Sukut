import SwiftUI

/// Choices kept on this iPhone.
@MainActor @Observable final class Preferences {
    static let shared = Preferences()
    enum Appearance: String, CaseIterable, Identifiable {
        case system, light, dark
        var id: String { rawValue }
        var title: String {
            switch self {
            case .system: L("System", "النظام")
            case .light: L("Light", "فاتح")
            case .dark: L("Dark", "داكن")
            }
        }
        var style: UIUserInterfaceStyle { self == .light ? .light : self == .dark ? .dark : .unspecified }
    }
    /// How large the apps on Home are.
    enum AppSize: String, CaseIterable, Identifiable {
        case small, medium, large
        var id: String { rawValue }
        var title: String {
            switch self {
            case .small: L("Small", "صغير")
            case .medium: L("Medium", "متوسط")
            case .large: L("Large", "كبير")
            }
        }
        /// The side of an icon, and the least width of a column.
        var side: CGFloat { self == .small ? 54 : self == .medium ? 63 : 88 }
        var column: CGFloat { self == .small ? 58 : self == .medium ? 72 : 98 }
    }

    var appearance: Appearance { didSet { memory.set(appearance.rawValue, forKey: "appearance"); applyAppearance() } }
    var appSize: AppSize { didSet { memory.set(appSize.rawValue, forKey: "appSize") } }
    var introSeen: Bool { didSet { memory.set(introSeen, forKey: "introSeen") } }
    /// The one hint about س, over the first website.
    var hintSeen: Bool { didSet { memory.set(hintSeen, forKey: "hintSeen") } }
    @ObservationIgnored private let memory = UserDefaults.standard

    private init() {
        appearance = memory.string(forKey: "appearance").flatMap(Appearance.init) ?? .system
        appSize = memory.string(forKey: "appSize").flatMap(AppSize.init) ?? .medium
        introSeen = memory.bool(forKey: "introSeen")
        hintSeen = memory.bool(forKey: "hintSeen")
    }
    func applyAppearance() {
        for case let scene as UIWindowScene in UIApplication.shared.connectedScenes {
            for window in scene.windows { window.overrideUserInterfaceStyle = appearance.style }
        }
    }
}
