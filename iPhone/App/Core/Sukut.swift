import SwiftUI

/// The one Sukut setting that every page and video follows: on or off, the mode and the background level.
@MainActor @Observable final class Sukut {
    static let shared = Sukut()

    var isOn: Bool { didSet { if isOn != oldValue { Self.memory.set(isOn, forKey: "on"); everywhere { $0.setOn(isOn) }; videos() } } }
    var mode: PageFilter.Mode { didSet { if mode != oldValue { remember(); applyMode() } } }
    /// Custom Mix, from −20 to +10 dB. Dragging changes the number at once and the sound a moment later,
    /// because each change makes Sukut filter the coming seconds again.
    var background: Int { didSet { if background != oldValue { remember(); applySoon() } } }

    @ObservationIgnored private let filters = NSHashTable<PageFilter>.weakObjects()
    @ObservationIgnored private var soon: Task<Void, Never>?
    /// Open video players listen here, each under its own name.
    @ObservationIgnored private var players: [ObjectIdentifier: () -> Void] = [:]
    func listen(_ player: AnyObject, _ change: (() -> Void)?) { players[ObjectIdentifier(player)] = change }
    private static let memory = UserDefaults.standard

    private init() {
        let memory = Self.memory
        // "startsOn" was a choice in Settings before Sukut remembered whether it was on.
        isOn = memory.object(forKey: "on") != nil ? memory.bool(forKey: "on") : memory.object(forKey: "startsOn") as? Bool ?? true
        mode = PageFilter.Mode(rawValue: memory.integer(forKey: "mode")) ?? .music
        background = max(-20, min(10, memory.object(forKey: "background") as? Int ?? -10))
    }

    /// Call once for each new page filter. It then follows every change.
    func add(_ filter: PageFilter) {
        filters.add(filter)
        filter.setMode(mode, background: background)
        if filter.isOn != isOn { filter.setOn(isOn) }
    }

    /// Engine levels in decibels, for the person's own videos.
    var levels: (voice: Int32, music: Int32, background: Int32) { Self.levels(mode, background: background) }
    static func levels(_ mode: PageFilter.Mode, background: Int) -> (voice: Int32, music: Int32, background: Int32) {
        (0, -100, mode == .strict ? -100 : mode == .custom ? Int32(background) : 0)
    }

    /// True also while nothing plays.
    static let offSummary = L("You hear the original sound", "تسمع الصوت الأصلي")

    /// One line about what the mode mutes, as on Android.
    var summary: String {
        switch mode {
        case .music: L("Music muted, voices and sounds stay", "الموسيقى مكتومة، ويبقى الكلام والمؤثرات")
        case .custom: L("Music muted, background \(decibels(background))", "الموسيقى مكتومة، الخلفية \(decibels(background))")
        case .strict: L("Only voices stay", "يبقى الكلام فقط")
        }
    }

    /// Chooses a mode, or nothing for the original sound.
    func choose(_ new: PageFilter.Mode?) {
        if let new { mode = new }
        isOn = new != nil
    }

    private func everywhere(_ change: (PageFilter) -> Void) { filters.allObjects.forEach(change) }
    private func videos() { players.values.forEach { $0() } }
    private func applyMode() {
        soon?.cancel()
        everywhere { $0.setMode(mode, background: background) }
        videos()
    }
    private func applySoon() {
        soon?.cancel()
        soon = Task { try? await Task.sleep(for: .milliseconds(220)); if !Task.isCancelled { applyMode() } }
    }
    private func remember() {
        Self.memory.set(mode.rawValue, forKey: "mode")
        Self.memory.set(background, forKey: "background")
    }
}

extension PageFilter.Mode: CaseIterable, Identifiable {
    public static var allCases: [PageFilter.Mode] { [.music, .custom, .strict] }
    public var id: Int { rawValue }

    var title: String {
        switch self {
        case .music: L("Music Filter", "مرشّح الموسيقى")
        case .custom: L("Custom Mix", "مزج مخصّص")
        case .strict: L("Strict", "صارم")
        }
    }
    var detail: String {
        switch self {
        case .music: L("Keeps speech and other sounds. Some instruments may still be audible.", "يُبقي الكلام والأصوات الأخرى. قد تظل بعض الآلات مسموعة.")
        case .custom: L("Keeps speech and lets you set how loud the background is.", "يُبقي الكلام ويتيح لك ضبط مستوى أصوات الخلفية.")
        case .strict: L("Keeps speech only. Some effects may disappear.", "يُبقي الكلام فقط. قد تختفي بعض المؤثرات أيضًا.")
        }
    }
}
