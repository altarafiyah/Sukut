import AVFoundation
import SwiftUI

@main
final class SukutApp: UIResponder, UIApplicationDelegate {
    func application(_ application: UIApplication, willFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        // Videos that were opened or being saved when Sukut was closed. Nothing else is kept here.
        let files = FileManager.default, place = files.temporaryDirectory
        for one in (try? files.contentsOfDirectory(at: place, includingPropertiesForKeys: nil)) ?? [] where !Inbox.places.contains(where: { $0.lastPathComponent == one.lastPathComponent }) { try? files.removeItem(at: one) }
        // A file that another app is handing over right now may already be in the inbox. Without a date it stays.
        for inbox in Inbox.places {
            for one in (try? files.contentsOfDirectory(at: inbox, includingPropertiesForKeys: [.addedToDirectoryDateKey, .creationDateKey])) ?? [] {
                let dates = try? one.resourceValues(forKeys: [.addedToDirectoryDateKey, .creationDateKey])
                if let since = dates?.addedToDirectoryDate ?? dates?.creationDate, since.timeIntervalSinceNow < -300 { try? files.removeItem(at: one) }
            }
        }
        // Sukut is for listening, so the mute switch doesn't silence it, not even before the first page has opened.
        try? AVAudioSession.sharedInstance().setCategory(.playback)
        return true
    }
    func application(_ application: UIApplication, configurationForConnecting session: UISceneSession, options: UIScene.ConnectionOptions) -> UISceneConfiguration {
        let configuration = UISceneConfiguration(name: nil, sessionRole: session.role)
        configuration.delegateClass = SukutScene.self
        return configuration
    }
}

/// Where iOS leaves files that other apps hand to Sukut, depending on how they came.
enum Inbox {
    static let places = [URL.documentsDirectory.appendingPathComponent("Inbox"), FileManager.default.temporaryDirectory.appendingPathComponent(Bundle.main.bundleIdentifier! + "-Inbox")]
    static func has(_ file: URL) -> Bool {
        let folder = file.resolvingSymlinksInPath().deletingLastPathComponent().path
        return places.contains { $0.resolvingSymlinksInPath().path == folder }
    }
}

final class SukutScene: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?
    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options: UIScene.ConnectionOptions) {
        guard let scene = scene as? UIWindowScene else { return }
        #if DEBUG
        Showcase.prepare()
        #endif
        let window = UIWindow(windowScene: scene)
        window.tintColor = Theme.accent
        window.rootViewController = BrowserController()
        self.window = window
        Preferences.shared.applyAppearance()
        window.overrideUserInterfaceStyle = Preferences.shared.appearance.style
        window.makeKeyAndVisible()
        receive(options.urlContexts)
    }
    /// A video or recording from another app, for example "Open in Sukut" in Files.
    func scene(_ scene: UIScene, openURLContexts contexts: Set<UIOpenURLContext>) { receive(contexts) }
    private func receive(_ contexts: Set<UIOpenURLContext>) {
        guard !contexts.isEmpty else { return }
        (window?.rootViewController as? BrowserController)?.receive(contexts.map(\.url))
    }
}
