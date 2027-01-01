import SwiftUI
import WebKit

/// A web view with its own filter and ad blocker. Filters are used again after a page closes,
/// because each one owns copies of the model.
@MainActor final class LivePage {
    let web: WKWebView, filter: PageFilter, ads = AdBlocker()
    private static var spare: [PageFilter] = []

    init(_ configuration: WKWebViewConfiguration? = nil) {
        // A page opened by another page must keep the configuration WebKit made, but gets a filter of its own.
        let configuration = configuration ?? WKWebViewConfiguration()
        configuration.userContentController = WKUserContentController()
        configuration.applicationNameForUserAgent = "Version/26.5 Mobile/15E148 Safari/604.1"
        // A television would fetch the video itself and play its original sound. Headphones and speakers are not affected.
        configuration.allowsAirPlayForMediaPlayback = false
        filter = Self.spare.popLast() ?? PageFilter()
        filter.attach(to: configuration)
        ads.attach(to: configuration)
        #if SUKUT_CHECKS
        Checks.prepare(configuration)
        #endif
        web = WKWebView(frame: CGRect(x: 0, y: 0, width: 390, height: 844), configuration: configuration)
        filter.web = web
        web.allowsBackForwardNavigationGestures = true
        web.underPageBackgroundColor = Theme.page
        #if DEBUG
        web.isInspectable = true
        #endif
        Sukut.shared.add(filter)
    }
    func end() {
        web.stopLoading()
        web.navigationDelegate = nil
        web.uiDelegate = nil
        web.closeAllMediaPresentations {}
        web.configuration.userContentController.removeAllUserScripts()
        web.configuration.userContentController.removeAllScriptMessageHandlers()
        web.removeFromSuperview()
        filter.onState = nil
        filter.web = nil
        if Self.spare.count < 2 { Self.spare.append(filter) }
    }
}

/// The saved ad blocking choices, for screens without a page. Every page reads the same ones.
@MainActor enum AdRules { static let shared = AdBlocker() }

/// One page of an app. Its web view exists only while it is needed.
@MainActor @Observable final class AppPage: Identifiable {
    nonisolated let id = UUID()
    private(set) var url: URL?
    private(set) var progress = 0.0
    private(set) var loading = false
    private(set) var canGoBack = false
    private(set) var state = SoundState.idle
    /// Whether the page is dark, so that the clock above it stays readable. Nothing until the page has a color.
    private(set) var darkPage: Bool? { didSet { browser?.colorPage() } }
    /// Why the page did not open, in words for the person.
    private(set) var problem: PageProblem? { didSet { if (problem == nil) != (oldValue == nil) { problemChanged() } } }
    /// The address that did not open. The web view itself still holds the page before it.
    @ObservationIgnored private var wanted: URL?
    @ObservationIgnored private(set) var live: LivePage?
    @ObservationIgnored private var watching: [NSKeyValueObservation] = []
    /// Where the page was, with the pages before it and how far it was scrolled.
    @ObservationIgnored private var kept: Any?
    /// Where to begin when nothing is kept, or when it can't be used any more.
    @ObservationIgnored private let start: URL?
    @ObservationIgnored weak var browser: BrowserController?
    @ObservationIgnored var lastShown = Date()
    @ObservationIgnored private(set) var hidden = true
    /// Questions this page has asked, and whether the person stopped them.
    @ObservationIgnored var questions = 0
    @ObservationIgnored var silenced = false
    @ObservationIgnored private var asked = ""
    @ObservationIgnored private var looking: Task<Void, Never>?
    @ObservationIgnored private var topIsDark: Bool?
    @ObservationIgnored private var pageIsDark: Bool?

    init(browser: BrowserController?, start: URL? = nil, kept: Data? = nil) {
        self.browser = browser
        self.start = start
        self.kept = kept
        url = start
    }

    var hasPage: Bool { url != nil }
    var host: String { url?.host()?.replacing(/^(www|m|mobile)\./, with: "") ?? "" }
    var isSecure: Bool { url?.scheme == "https" }
    /// The web view, made when it is first needed.
    @discardableResult func page(_ configuration: WKWebViewConfiguration? = nil) -> LivePage {
        if let live { return live }
        let page = LivePage(configuration), web = page.web
        live = page
        web.navigationDelegate = browser
        web.uiDelegate = browser
        page.filter.onState = { [weak self] state in self?.heard(SoundState(state)) }
        state = Sukut.shared.isOn ? .idle : .off
        watching = [
            web.observe(\.url) { [weak self] web, _ in MainActor.assumeIsolated { if let self, self.problem == nil, let url = web.url { self.url = url; self.lookAtTop() } } },
            web.observe(\.estimatedProgress) { [weak self] web, _ in MainActor.assumeIsolated { self?.progress = web.estimatedProgress } },
            web.observe(\.isLoading) { [weak self] web, _ in MainActor.assumeIsolated { self?.loading = web.isLoading; self?.lookAtTop() } },
            web.observe(\.canGoBack) { [weak self] web, _ in MainActor.assumeIsolated { self?.canGoBack = web.canGoBack } },
            web.observe(\.underPageBackgroundColor) { [weak self] _, _ in MainActor.assumeIsolated { self?.readColor() } }]
        if let kept {
            web.interactionState = kept
            self.kept = nil
            // Another version of iOS may have written it. Then the app begins at its first page.
            if web.backForwardList.currentItem == nil, let url { web.load(URLRequest(url: url)) }
        } else if let url { web.load(URLRequest(url: url)) }
        return page
    }
    /// The strip behind the clock takes the page's own color once the page is there.
    func pageArrived() {
        if host != asked { questions = 0; silenced = false; asked = host }  // loading again does not bring stopped messages back
        live?.web.underPageBackgroundColor = nil
        topIsDark = nil
        readColor()
        lookAtTop()
    }
    private func readColor() {
        guard let web = live?.web, url != nil, let color = web.underPageBackgroundColor?.resolvedColor(with: web.traitCollection) else { darkPage = nil; return }
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        guard color.getRed(&red, green: &green, blue: &blue, alpha: &alpha), alpha > 0.5 else { darkPage = nil; return }
        pageIsDark = 0.299 * red + 0.587 * green + 0.114 * blue < 0.5
        darkPage = topIsDark ?? pageIsDark
    }
    /// Behind the clock WebKit shows the page, its color or the color of its top bar. So this looks at the real pixels there,
    /// a few times, because pages build their bars after they have arrived. The tiny picture is not kept.
    func lookAtTop() {
        looking?.cancel()
        guard !hidden else { return }
        looking = Task { [weak self] in
            for pause in [0.25, 1, 2.5] {
                try? await Task.sleep(for: .seconds(pause))
                guard !Task.isCancelled, let self, let web = self.live?.web, let window = web.window, window.safeAreaInsets.top > 15 else { return }
                let strip = WKSnapshotConfiguration()
                strip.rect = CGRect(x: 0, y: 0, width: web.bounds.width, height: window.safeAreaInsets.top)
                strip.snapshotWidth = 16
                strip.afterScreenUpdates = false
                let picture = try? await web.takeSnapshot(configuration: strip)
                guard !Task.isCancelled else { return }
                if let light = picture?.cgImage?.averageLight { self.topIsDark = light < 0.5; self.darkPage = self.topIsDark }
            }
        }
    }
    private func heard(_ new: SoundState) { if state != new { state = new } }

    func load(_ address: URL) {
        problem = nil
        kept = nil
        let page = live ?? { url = nil; return self.page() }()
        url = address
        page.web.load(URLRequest(url: address))
    }
    func reload() {
        if let wanted, problem != nil { return load(wanted) }
        problem = nil
        guard let live else { page(); return }
        if live.web.url == nil, let url { live.web.load(URLRequest(url: url)) } else { live.web.reload() }
    }

    /// A page that is not on screen makes no sound and cannot start any.
    func setHidden(_ hidden: Bool) {
        self.hidden = hidden
        quieten()
    }
    /// The same goes for a page behind the notice that another one did not open: nobody could see or pause it.
    private var covered: Bool { hidden || problem != nil }
    private func quieten() {
        guard let web = live?.web else { return }
        if covered {
            // Pausing takes a moment. The person may be back before it ends.
            web.pauseAllMediaPlayback { [weak self, weak web] in if self?.covered == true { web?.setAllMediaPlaybackSuspended(true) {} } }
            web.closeAllMediaPresentations {}
        } else { web.setAllMediaPlaybackSuspended(false) {} }
    }

    func failed(_ problem: PageProblem, at address: URL?) {
        self.problem = problem
        wanted = address
        if let address { url = address }
    }
    /// Something opens again.
    func forgetProblem() { problem = nil }
    /// Back from a page that did not open leads to the page before it. Says no if there is none.
    func returnFromProblem() -> Bool {
        guard problem != nil, let wanted, let before = live?.web.url, before != wanted else { return false }
        problem = nil
        return true
    }
    private func problemChanged() {
        if problem == nil {
            wanted = nil
            if let now = live?.web.url { url = now }
        }
        quieten()
        browser?.refreshNotice()
    }
    /// The place of this page, to be kept for the next time.
    var place: Data? { (live?.web.interactionState ?? kept) as? Data }
    /// The first page of the app, or of the website that is shown.
    func openStart() { if let start { load(start) } else if let url, let first = Sites.site(for: url).flatMap({ URL(string: $0.url) }) { load(first) } }

    /// Frees the memory of a hidden page. It opens again at the same place.
    func sleep() {
        guard let live else { return }
        looking?.cancel()
        kept = live.web.interactionState
        watching = []
        live.end()
        self.live = nil
        state = Sukut.shared.isOn ? .idle : .off
        loading = false
    }
    /// The page's program ended, so nothing plays any more.
    func stopped() { problem = .crashed; loading = false; state = Sukut.shared.isOn ? .idle : .off }
    func close() { looking?.cancel(); watching = []; live?.end(); live = nil }
}

struct PageProblem: Equatable {
    let title: String, detail: String, symbol: String

    init?(_ error: Error) {
        let error = error as NSError
        // Stopped by the person, or replaced by the next page.
        if error.code == NSURLErrorCancelled || (error.domain == "WebKitErrorDomain" && [102, 204].contains(error.code)) { return nil }
        switch error.code {
        case NSURLErrorNotConnectedToInternet, NSURLErrorDataNotAllowed, NSURLErrorInternationalRoamingOff:
            (title, detail, symbol) = (L("No internet connection", "لا اتصال بالإنترنت"), L("Check Wi‑Fi or mobile data, then try again.", "تحقّق من Wi‑Fi أو بيانات الهاتف، ثم أعد المحاولة."), "wifi.slash")
        case NSURLErrorCannotFindHost, NSURLErrorDNSLookupFailed, NSURLErrorBadURL, NSURLErrorUnsupportedURL:
            (title, detail, symbol) = (L("Website not found", "تعذّر العثور على الموقع"), L("Go back and check the spelling of the address.", "ارجع وتحقّق من كتابة العنوان."), "questionmark.circle")
        case NSURLErrorServerCertificateUntrusted, NSURLErrorServerCertificateHasBadDate, NSURLErrorServerCertificateHasUnknownRoot, NSURLErrorServerCertificateNotYetValid, NSURLErrorSecureConnectionFailed, NSURLErrorClientCertificateRejected:
            (title, detail, symbol) = (L("This connection isn’t secure", "هذا الاتصال غير آمن"), L("Someone could read what you send to this website, so Sukut didn’t open it.", "قد يطّلع آخرون على ما ترسله إلى هذا الموقع، لذا لم يفتحه سُكوت."), "lock.slash")
        case NSURLErrorTimedOut, NSURLErrorCannotConnectToHost, NSURLErrorNetworkConnectionLost:
            (title, detail, symbol) = (L("The website didn’t answer", "لم يستجب الموقع"), L("It may be busy. Try again in a moment.", "قد يكون مشغولًا. أعد المحاولة بعد لحظات."), "clock.badge.exclamationmark")
        default:
            (title, detail, symbol) = (L("This page didn’t open", "تعذّر فتح هذه الصفحة"), error.localizedDescription, "exclamationmark.triangle")
        }
    }
    init(title: String, detail: String, symbol: String) { self.title = title; self.detail = detail; self.symbol = symbol }
    static let crashed = PageProblem(title: L("This page stopped", "توقّفت هذه الصفحة"), detail: L("The website used too much memory or had a fault. Open it again to go on.", "استهلك الموقع ذاكرة كبيرة أو حدث فيه خلل. أعد فتحه للمتابعة."), symbol: "exclamationmark.triangle")
}

/// An app that was opened: its page, and above it the windows that the page opened itself, for example to sign in.
@MainActor final class OpenApp: Identifiable {
    /// The app on Home. Nothing while a website is being looked for.
    var site: UUID?
    fileprivate(set) var pages: [AppPage]
    var page: AppPage { pages[pages.count - 1] }
    fileprivate var lastShown = Date()
    fileprivate init(site: UUID?, page: AppPage) { self.site = site; pages = [page] }
}

/// The apps that are open. Only the one in front plays, and few of them stay in memory.
@MainActor @Observable final class AppStore {
    private(set) var open: [OpenApp] = []
    /// The app in front, and its page. Nothing on Home.
    private(set) var current: OpenApp?
    private(set) var page: AppPage?
    @ObservationIgnored weak var browser: BrowserController?
    /// Hidden apps that keep their page in memory. The others open again at the same place.
    @ObservationIgnored private let awake = 2

    init(browser: BrowserController) { self.browser = browser }

    var pages: [AppPage] { open.flatMap(\.pages) }
    func owner(of page: AppPage) -> OpenApp? { open.first { $0.pages.contains { $0 === page } } }

    /// The app of this website on Home, where it was left.
    func app(for site: Site) -> OpenApp {
        if let app = open.first(where: { $0.site == site.id }) { return app }
        let app = OpenApp(site: site.id, page: AppPage(browser: browser, start: URL(string: site.url), kept: AppShelf.read(site.id)))
        open.append(app)
        return app
    }
    /// The place where any website can be opened before it is added to Home.
    var visitor: OpenApp {
        if let app = open.first(where: { $0.site == nil }) { return app }
        let app = OpenApp(site: nil, page: AppPage(browser: browser))
        open.append(app)
        return app
    }
    func show(_ app: OpenApp?) {
        if let now = current, now !== app { now.lastShown = Date(); keep(now) }
        current = app
        page = app?.page
        app?.lastShown = Date()
        for other in pages where other !== page { other.setHidden(true) }
        page?.setHidden(false)
        rest(keeping: awake)
    }
    /// A window above the page that opened it.
    func push(_ page: AppPage, on app: OpenApp) {
        app.pages.append(page)
        if app === current { show(app) }
    }
    func pop(_ page: AppPage) {
        guard let app = owner(of: page), app.pages.count > 1 else { return }
        page.close()
        app.pages.removeAll { $0 === page }
        if app === current { show(app) }
    }
    /// The website that was being looked at is on Home now.
    func adopt(_ site: Site) { visitor.site = site.id; current.map(keep) }

    func close(_ app: OpenApp) {
        app.pages.forEach { $0.close() }
        open.removeAll { $0 === app }
        if current === app { current = nil; page = nil }
    }
    func close(_ site: Site) { if let app = open.first(where: { $0.site == site.id }) { close(app) } }
    func closeAll() { open.forEach(close); AppShelf.clear() }

    /// Writes down where an app is.
    private func keep(_ app: OpenApp) { if let site = app.site { AppShelf.write(app.pages[0].place, for: site) } }
    func keepAll() { open.filter { $0.pages[0].live != nil }.forEach(keep) }
    func rest(keeping count: Int) {
        let hidden = open.filter { $0 !== current && $0.pages.contains { $0.live != nil } }.sorted { $0.lastShown > $1.lastShown }
        hidden.dropFirst(count).forEach { $0.pages.forEach { $0.sleep() } }
    }
}

/// Remembers where each app on Home was left: its page, the pages before it and how far it was scrolled. The files stay on
/// this iPhone, outside its backup, locked with it, and "Sign out of all apps" deletes them.
@MainActor enum AppShelf {
    private static let folder = URL.applicationSupportDirectory.appendingPathComponent("Apps", isDirectory: true)
    private static func file(_ site: UUID) -> URL { folder.appendingPathComponent(site.uuidString) }

    static func read(_ site: UUID) -> Data? { try? Data(contentsOf: file(site)) }
    static func write(_ place: Data?, for site: UUID) {
        guard let place else { return }
        var folder = folder, values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try? folder.setResourceValues(values)
        try? place.write(to: file(site), options: [.atomic, .completeFileProtection])
    }
    static func remove(_ site: UUID) { try? FileManager.default.removeItem(at: file(site)) }
    static func clear() { try? FileManager.default.removeItem(at: folder) }
    /// Apps that are not on Home any more leave nothing behind.
    static func tidy() {
        let there = Set(Sites.shared.all.map(\.id.uuidString))
        for one in (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] where !there.contains(one.lastPathComponent) { try? FileManager.default.removeItem(at: one) }
    }
}

private extension CGImage {
    /// From 0 (black) to 1 (white).
    var averageLight: Double? {
        var gray: UInt8 = 0
        guard let place = CGContext(data: &gray, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 1, space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue) else { return nil }
        place.interpolationQuality = .medium
        place.draw(self, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        return Double(gray) / 255
    }
}
