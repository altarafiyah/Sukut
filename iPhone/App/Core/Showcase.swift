#if DEBUG
import SwiftUI

/// Development only: opens one screen directly, for example `-show panel -url http://127.0.0.1:8765/index.html -mode custom`.
@MainActor enum Showcase {
    static func value(_ name: String) -> String? {
        let all = ProcessInfo.processInfo.arguments
        guard let i = all.firstIndex(of: "-" + name), i + 1 < all.count else { return nil }
        return all[i + 1]
    }
    /// Before the first screen. `-fresh YES` forgets every choice, like a new installation.
    static func prepare() {
        if value("fresh") != nil, let name = Bundle.main.bundleIdentifier { UserDefaults.standard.removePersistentDomain(forName: name) }
        guard let screen = value("show") else { return }
        Preferences.shared.introSeen = screen != "intro"
        Preferences.shared.hintSeen = screen != "hint"
    }
    static func run(_ browser: BrowserController) {
        guard let screen = value("show") else { return }
        if let mode = value("mode") { Sukut.shared.mode = mode == "custom" ? .custom : mode == "strict" ? .strict : .music }
        if value("off") != nil { Sukut.shared.isOn = false }
        if let url = value("url") { browser.open(url) }
        Task {
            // `-size 375x667` is the room of an iPhone SE on a bigger one, `-turn YES` holds it sideways.
            let size = (value("size") ?? "").split(separator: "x").compactMap { Double($0) }
            if size.count == 2, let window = browser.view.window { window.frame = CGRect(x: 0, y: 0, width: size[0], height: size[1]) }
            if value("turn") != nil { browser.view.window?.windowScene?.requestGeometryUpdate(.iOS(interfaceOrientations: .landscapeRight)) }
            try? await Task.sleep(for: .seconds(Double(value("wait") ?? "") ?? 2.5))
            switch screen {
            case "panel": browser.showSukut()
            case "settings": browser.go(.settings)
            case "edit": browser.bar.editing = true
            case "small": browser.setSmall(true)
            // Leaves the app again: `-show home -url …` shows Home as it looks afterwards.
            case "back": browser.showHome()
            case "gallery": browser.openGallery()
            // "Filter a file" with the given files, in one of its states.
            case "files", "file": await files(browser, one: screen == "file")
            case "player", "player-panel":
                guard let path = value("file") else { return }
                let copy = FileManager.default.temporaryDirectory.appendingPathComponent(URL(fileURLWithPath: path).lastPathComponent)
                try? FileManager.default.removeItem(at: copy)
                try? FileManager.default.copyItem(atPath: path, toPath: copy.path)
                let player = VideoController(source: .file(copy))
                browser.present(player, animated: false)
                try? await Task.sleep(for: .seconds(2))
                if screen == "player-panel" { player.showSukut() }
            // Ends the page's own program, as iOS does when memory is short.
            case "crash":
                try? await Task.sleep(for: .seconds(4))
                _ = browser.store.page?.live?.web.perform(NSSelectorFromString("_killWebContentProcess"))
            // Opens every app on Home one after the other and says how many keep a page in memory.
            case "many":
                for site in Sites.shared.all where !site.isGallery { browser.open(site); try? await Task.sleep(for: .seconds(1)) }
                browser.showHome()
                browser.bar.say("memorychip", "\(browser.store.open.count) apps, \(browser.store.pages.filter { $0.live != nil }.count) awake")
            default: break
            }
        }
    }
    private static func files(_ browser: BrowserController, one: Bool) async {
        let list = FileList.shared
        list.clear()
        let places = (value("file") ?? "").split(separator: "|").compactMap { path -> URL? in
            let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString), place = folder.appendingPathComponent(URL(fileURLWithPath: String(path)).lastPathComponent)
            try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            return (try? FileManager.default.copyItem(atPath: String(path), toPath: place.path)) == nil ? nil : place
        }
        let items = list.add(places.map { .file($0) })
        browser.showFiles(one ? items.first : nil)
        try? await Task.sleep(for: .seconds(2))
        guard let first = items.first else { return }
        switch value("state") {
        case "trim": first.trim(start: 1, end: max(2, floor(first.length) - 1)); var next = first.choice; next.louder = true; first.choose(next)
        case "saved": list.filter(one ? [first] : items)
        default: break
        }
    }
}
#endif
