import SwiftUI

/// One app on Home: a website that Sukut opens like an app, or the person's own videos.
struct Site: Codable, Identifiable, Hashable {
    var id = UUID()
    var name: String
    var url: String
    /// The name of its logo for the apps Sukut knows, for example "youtube". "gallery" is the person's own videos.
    var known: String?

    var host: String { URL(string: url)?.host().map(Address.base) ?? url }
    var isGallery: Bool { known == "gallery" }
}

/// The apps on Home, in the person's own order.
@MainActor @Observable final class Sites {
    static let shared = Sites()
    static let gallery = Site(name: L("Gallery", "المعرض"), url: "sukut:gallery", known: "gallery")
    /// The apps a new Home starts with.
    static let first = [Site(name: L("YouTube", "يوتيوب"), url: "https://m.youtube.com/", known: "youtube"),
                        Site(name: L("Instagram", "إنستغرام"), url: "https://www.instagram.com/", known: "instagram"),
                        Site(name: L("TikTok", "تيك توك"), url: "https://www.tiktok.com/", known: "tiktok"), gallery]
    /// Every app that Sukut offers by itself.
    static let known = first.filter { !$0.isGallery } + [
        Site(name: L("Facebook", "فيسبوك"), url: "https://m.facebook.com/", known: "facebook"),
        Site(name: L("X", "إكس"), url: "https://x.com/", known: "x"),
        Site(name: L("Snapchat", "سناب شات"), url: "https://www.snapchat.com/", known: "snapchat"),
        Site(name: L("Twitch", "تويتش"), url: "https://m.twitch.tv/", known: "twitch"), gallery]
    private static let ownNames: Set = ["YouTube", "Instagram", "TikTok", "Facebook", "X", "Snapchat", "Twitch", "Gallery", "يوتيوب", "إنستغرام", "تيك توك", "فيسبوك", "إكس", "سناب شات", "تويتش", "المعرض"]

    private(set) var all: [Site] { didSet { UserDefaults.standard.set(try? JSONEncoder().encode(all), forKey: "websites") } }

    private init() {
        let memory = UserDefaults.standard, saved = memory.data(forKey: "websites").flatMap { try? JSONDecoder().decode([Site].self, from: $0) }
        // Sukut's own names follow the language. Names the person typed stay as they are.
        all = saved?.map { site in
            var site = site
            if let known = Self.known.first(where: { $0.known == site.known }), Self.ownNames.contains(site.name) { site.name = known.name }
            return site
        } ?? Self.first
        // Earlier versions kept the Gallery beside the websites.
        if saved != nil, !memory.bool(forKey: "galleryIsAnApp"), !all.contains(where: \.isGallery) { all.append(Self.gallery) }
        memory.set(true, forKey: "galleryIsAnApp")
        memory.set(try? JSONEncoder().encode(all), forKey: "websites")  // their identifiers must stay the same from now on
    }

    /// The apps Sukut knows that are not on Home.
    var missing: [Site] { Self.known.filter { !has($0) } }
    func has(_ known: Site) -> Bool { all.contains { $0.known == known.known || ($0.known == nil && $0.host == known.host) } }
    subscript(id: UUID?) -> Site? { all.first { $0.id == id } }

    func add(_ site: Site) { all.append(site) }
    func insert(_ site: Site, at place: Int) { all.insert(site, at: min(place, all.count)) }
    /// Takes an app from Home and says where it was, so that it can be put back.
    @discardableResult func remove(_ site: Site) -> Int? {
        guard let i = all.firstIndex(where: { $0.id == site.id }) else { return nil }
        all.remove(at: i)
        return i
    }
    /// Moves an app to the place of another one.
    func move(_ id: UUID, to other: UUID) {
        guard let from = all.firstIndex(where: { $0.id == id }), let to = all.firstIndex(where: { $0.id == other }), from != to else { return }
        var new = all
        new.insert(new.remove(at: from), at: to)
        all = new
    }
    func move(_ id: UUID, by step: Int) {
        guard let from = all.firstIndex(where: { $0.id == id }), all.indices.contains(from + step) else { return }
        move(id, to: all[from + step].id)
    }
    /// Nobody has changed Home yet.
    var isUntouched: Bool { all.map(\.known) == Self.first.map(\.known) }
    /// What was picked in the tour. The first time it becomes Home, later it is only added.
    func pick(_ names: Set<String>, first: Bool) {
        let picked = Self.known.filter { names.contains($0.known ?? "") }
        if first { all = picked } else { all += picked.filter { !has($0) } }
    }

    /// Whether this address is on Home already. Other pages of the same website are welcome.
    func has(_ url: URL, besides site: Site?) -> Bool { all.contains { $0.id != site?.id && URL(string: $0.url).map(Self.key) == Self.key(url) } }
    private static func key(_ url: URL) -> String {
        let host = (url.host() ?? "").lowercased().replacing(/^www\./, with: ""), path = url.path(percentEncoded: true)
        return host + ":\(url.port ?? 0)" + (path.hasSuffix("/") ? String(path.dropLast()) : path) + "?" + (url.query() ?? "")
    }
    /// The app on Home that this address belongs to, also for a part of its website.
    func app(for url: URL) -> Site? {
        guard let host = url.host().map(Address.base) else { return nil }
        return all.first { site in
            guard !site.isGallery, let place = URL(string: site.url), let own = place.host().map(Address.base), place.port == url.port else { return false }
            return host == own || host.hasSuffix("." + own)
        }
    }
    func contains(_ url: URL?) -> Bool { url.flatMap(app) != nil }
    /// An app for the website of this page. It begins at the website's first page.
    static func site(for url: URL) -> Site? {
        guard let host = url.host(), let scheme = url.scheme, ["http", "https"].contains(scheme) else { return nil }
        let base = Address.base(host)
        if let own = known.first(where: { !$0.isGallery && $0.host == base }) { return own }
        let word = base.split(separator: ".").first.map(String.init) ?? base
        let numeric = base.allSatisfy { $0.isNumber || $0 == "." }
        return Site(name: numeric ? base : word.prefix(1).uppercased() + word.dropFirst(), url: scheme + "://" + host + (url.port.map { ":\($0)" } ?? "") + "/")
    }
    func change(_ site: Site, name: String, url: URL) {
        guard let i = all.firstIndex(where: { $0.id == site.id }) else { return }
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        if !all[i].isGallery, all[i].url != url.absoluteString {
            all[i].known = nil
            all[i].url = url.absoluteString
        }
        all[i].name = name.isEmpty ? all[i].host : name
    }
    func rename(_ site: Site, to name: String) {
        let name = name.trimmingCharacters(in: .whitespacesAndNewlines)
        if let i = all.firstIndex(where: { $0.id == site.id }), !name.isEmpty { all[i].name = name }
    }
}

/// Decides whether typed text is an address or words to search for.
enum Address {
    /// "youtube.com" for "m.youtube.com".
    static func base(_ host: String) -> String {
        let host = host.lowercased()
        for start in ["www.", "m.", "mobile."] where host.hasPrefix(start) && host.dropFirst(start.count).contains(".") { return String(host.dropFirst(start.count)) }
        return host
    }
    static func url(_ typed: String) -> URL? {
        let text = typed.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty, text.rangeOfCharacter(from: .whitespacesAndNewlines) == nil else { return nil }
        if text.contains("://") {
            guard let url = URL(string: text), ["http", "https"].contains(url.scheme?.lowercased() ?? ""), let host = url.host(percentEncoded: true), !host.isEmpty, !host.contains("%") else { return nil }
            return url
        }
        guard let url = URL(string: "https://" + text), let host = url.host(), !host.isEmpty, url.user() == nil else { return nil }
        let parts = host.split(separator: ".", omittingEmptySubsequences: false)
        let numeric = parts.count == 4 && parts.allSatisfy { UInt8($0) != nil }
        if host == "localhost" || numeric { return URL(string: "http://" + text) }
        // "example.com" is an address, "3.14" and "e.g." are not.
        guard parts.count > 1, parts.allSatisfy({ !$0.isEmpty }), let last = parts.last, last.count > 1, last.contains(where: \.isLetter) else { return nil }
        return url
    }
    static func search(_ words: String) -> URL {
        var parts = URLComponents(string: "https://www.google.com/search")!
        parts.queryItems = [URLQueryItem(name: "q", value: words)]
        return parts.url!
    }
    static func destination(_ typed: String) -> URL? {
        let text = typed.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.isEmpty { return nil }
        // A pasted address with a mistake or a line break can hold private parts, so it is never sent to a search engine.
        if let known = url(text) { return known }
        let parts = text.components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }
        let isAddress = text.contains("://") || (parts[0].contains("/") && url(parts[0]) != nil)
        return isAddress ? url(parts.joined(separator: "%20")) : search(text)
    }
}
