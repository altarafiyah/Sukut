import Foundation

/// What the person hears at this moment, for pages and for their own videos.
/// The interface may say "Music is being removed" only for `filtering`.
enum SoundState: Equatable {
    case off, idle, waiting, filtering, silent, protected, unfiltered

    init(_ state: PageFilter.State) {
        switch state {
        case .off: self = .off
        case .idle: self = .idle
        case .waiting: self = .waiting
        case .filtering: self = .filtering
        case .silent: self = .silent
        case .protected: self = .protected
        case .format, .unreadable, .engine: self = .unfiltered
        }
    }
    init(_ state: SukutVideoState) {
        switch state {
        case .ready: self = .idle
        case .filtering: self = .filtering
        case .off: self = .off
        case .silent: self = .silent
        case .failed: self = .unfiltered
        default: self = .waiting
        }
    }

    /// Sound that Sukut cannot filter stays muted until the person turns Sukut off.
    var staysMuted: Bool { self == .protected || self == .unfiltered }

    var title: String {
        switch self {
        case .off: L("Sukut is off", "سُكوت متوقّف")
        case .idle: L("Sukut is on", "سُكوت يعمل")
        case .waiting: L("Preparing the sound…", "جارٍ تجهيز الصوت…")
        case .filtering: L("Music is being removed", "تُزال الموسيقى الآن")
        case .silent: L("No sound here", "لا صوت هنا")
        case .protected: L("Copy-protected sound", "صوت محمي من النسخ")
        case .unfiltered: L("Can’t filter this sound", "يتعذّر ترشيح هذا الصوت")
        }
    }
    @MainActor func detail(_ sukut: Sukut) -> String {
        switch self {
        case .off: Sukut.offSummary
        case .idle: sukut.summary
        case .waiting: L("The sound starts once it is filtered.", "يبدأ الصوت بعد ترشيحه.")
        case .filtering: sukut.summary
        case .silent: L("This video has no sound.", "لا صوت في هذا الفيديو.")
        case .protected, .unfiltered: L("It stays muted. Turn Sukut off to hear the original.", "سيبقى مكتومًا. أوقف سُكوت لسماع الصوت الأصلي.")
        }
    }
}
