import SwiftUI
import UniformTypeIdentifiers
import WebKit

/// The three places of the bar at the bottom.
enum Place: Int, CaseIterable { case home, files, settings }

/// The whole app: Home, Files and Settings, above them the app that is open, and the glass bar above everything.
final class BrowserController: UIViewController, UIDocumentPickerDelegate, UIGestureRecognizerDelegate {
    private(set) var store: AppStore!
    let sukut = Sukut.shared, bar = BarModel(), files = FilesController(embedded: true)
    /// The page in front, or the one that opens next.
    private var front: AppPage { store.page ?? store.visitor.page }
    var filter: PageFilter { front.page().filter }
    var ads: AdBlocker { front.page().ads }
    var web: WKWebView { front.page().web }

    private let glow = GlowView()
    /// Everything an open app consists of. It grows out of its icon and goes back into it.
    private let stage = UIView(), pages = UIView()
    private var home: UIHostingController<HomeView>!, settings: UIHostingController<SettingsView>!
    private var controls: UIHostingController<BrowserBar>!, notice: UIHostingController<PageNotice>!
    private var gallery: UINavigationController?
    private var tour: UIViewController?
    private weak var shown: WKWebView?
    /// Files that arrived before the tour was finished.
    private var received: (Bool, FileItem?) = (false, nil)
    private var moving = 0
    /// The Gallery is in front. It has no page.
    private(set) var showsGallery = false
    private var inApp: Bool { store.page != nil || showsGallery }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = Theme.page
        AppShelf.tidy()
        store = AppStore(browser: self)
        home = UIHostingController(rootView: HomeView(browser: self))
        settings = UIHostingController(rootView: SettingsView(browser: self))
        controls = UIHostingController(rootView: BrowserBar(browser: self, store: store, model: bar))
        controls.safeAreaRegions = []
        notice = UIHostingController(rootView: PageNotice(store: store))
        fill(view, with: glow)
        for part in [home, files, settings] as [UIViewController] { put(part, in: view) }
        fill(view, with: stage)
        fill(stage, with: pages)
        stage.backgroundColor = Theme.page
        stage.isHidden = true
        put(notice, in: stage)
        notice.view.isHidden = true
        let above = PassingView(model: bar)
        fill(view, with: above)
        put(controls, in: above)

        // Feeds such as Shorts scroll inside the page, where the web view's own scrolling cannot see it.
        let drag = UIPanGestureRecognizer(target: self, action: #selector(dragged))
        drag.cancelsTouchesInView = false
        drag.delegate = self
        pages.addGestureRecognizer(drag)
        // Swiping back on the first page of an app leads Home. On later pages the web view goes back itself.
        let edge = UIScreenEdgePanGestureRecognizer(target: self, action: #selector(swiped))
        edge.edges = arabic ? .right : .left
        edge.delegate = self
        stage.addGestureRecognizer(edge)
        self.edge = edge
        for (name, act) in [(UIApplication.didReceiveMemoryWarningNotification, { (all: AppStore) in all.rest(keeping: 0) }), (UIApplication.didEnterBackgroundNotification, { $0.keepAll() })] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in MainActor.assumeIsolated { if let all = self?.store { act(all) } } }
        }
        go(.home)
        #if SUKUT_CHECKS
        Task { await Checks.run(self) }
        #else
        #if DEBUG
        let step = Int(Showcase.value("step") ?? "") ?? 0
        #else
        let step = 0
        #endif
        if !Preferences.shared.introSeen { showTour(step: step) }
        #endif
        #if DEBUG
        Showcase.run(self)
        #endif
    }
    private weak var edge: UIScreenEdgePanGestureRecognizer?
    private func fill(_ place: UIView, with part: UIView) {
        part.frame = place.bounds
        part.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        place.addSubview(part)
    }
    private func put(_ part: UIViewController, in place: UIView) {
        addChild(part)
        part.view.backgroundColor = .clear
        fill(place, with: part.view)
        part.didMove(toParent: self)
    }

    override var childForStatusBarStyle: UIViewController? { nil }
    override var preferredStatusBarStyle: UIStatusBarStyle {
        if tour != nil { return .lightContent }
        guard let page = store?.page, page.problem == nil, let dark = page.darkPage else { return .default }
        return dark ? .lightContent : .darkContent
    }
    override func viewSafeAreaInsetsDidChange() { super.viewSafeAreaInsetsDidChange(); layoutPage() }
    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        let bottom = view.safeAreaInsets.bottom, sides = max(view.safeAreaInsets.left, view.safeAreaInsets.right)
        if bar.bottom != bottom { bar.bottom = bottom }
        if bar.sides != sides { bar.sides = sides }
        layoutPage()
    }

    // MARK: What is on screen

    func go(_ section: Place) {
        bar.section = section
        bar.editing = false
        hideBar(section == .files && files.showsOne)
        for (part, own) in [(home, Place.home), (files, .files), (settings, .settings)] as [(UIViewController, Place)] {
            let on = own == section, view = part.view!
            guard view.isHidden == on || view.alpha < 1 else { continue }
            view.isUserInteractionEnabled = on
            if on { view.isHidden = false; view.alpha = 0 }
            let still = UIAccessibility.isReduceMotionEnabled
            if !still, on { view.transform = CGAffineTransform(scaleX: 0.98, y: 0.98) }
            UIView.animate(withDuration: 0.28, delay: 0, options: [.allowUserInteraction, .beginFromCurrentState]) { view.alpha = on ? 1 : 0; view.transform = .identity } completion: { [weak self] _ in if self?.bar.section != own { view.isHidden = true } }
        }
        glow.faint = section != .home
        cover()
        UIAccessibility.post(notification: .screenChanged, argument: nil)
    }
    /// What lies under an open app can't be reached, not even by VoiceOver.
    private func cover() {
        for part in [home, files, settings] as [UIViewController] { part.view.accessibilityElementsHidden = inApp || tour != nil }
        controls.view.accessibilityElementsHidden = tour != nil
        glow.covered = inApp || tour != nil
        bar.inApp = inApp
        setNeedsStatusBarAppearanceUpdate()
        setNeedsUpdateOfHomeIndicatorAutoHidden()
    }

    /// Opens an app from Home where it was left.
    func open(_ site: Site) {
        if site.isGallery { _ = openGallery(); return }
        let app = store.app(for: site)
        show(app, from: site)
    }
    /// Loads an address in the app in front, or in the place for websites that are not on Home yet.
    func open(_ address: String) { if let url = URL(string: address) { open(url) } }
    func open(_ url: URL) {
        let app = store.current ?? store.visitor
        app.page.load(url)
        show(app, from: nil)
        refreshNotice()
    }
    /// Opens an address: in its app if that is on Home, otherwise in a fresh place.
    func visit(_ url: URL) {
        let site = Sites.shared.app(for: url)
        if site == nil { store.close(store.visitor) }
        whenFree { [weak self] in
            guard let self else { return }
            let app = site.map(self.store.app) ?? self.store.visitor
            app.page.load(url)
            self.show(app, from: nil)
        }
    }
    /// The app begins again at its first page the next time.
    func forget(_ site: Site) { store.close(site); AppShelf.remove(site.id) }
    private func show(_ app: OpenApp?, from site: Site?) {
        let was = inApp
        showsGallery = false
        gallery?.view.isHidden = true
        store.show(app)
        showCurrent()
        if !was, app != nil { grow(site, opening: true) }
    }
    /// Shows the page in front. Every other page is paused.
    func showCurrent() {
        guard isViewLoaded, let page = store.page else { return }
        if let panel = presentedViewController as? PanelController, panel.shownPage !== page { panel.close() }
        bar.small = false
        let web = page.page().web
        if web.superview !== pages { fillPage(web) }
        for other in pages.subviews where other !== web { other.isHidden = true }
        shown = web
        stage.isHidden = false
        page.setHidden(false)
        cover()
        refreshNotice()
        view.setNeedsLayout()
        page.lookAtTop()
        UIAccessibility.post(notification: .screenChanged, argument: nil)
    }
    private func fillPage(_ web: WKWebView) { web.frame = pages.bounds; pages.addSubview(web) }
    func refreshNotice() {
        guard isViewLoaded, notice != nil else { return }
        let page = store.page
        notice.view.isHidden = page?.problem == nil
        if let web = page?.live?.web, web === shown { web.isHidden = page?.problem != nil }  // also hides it from VoiceOver
        setNeedsStatusBarAppearanceUpdate()
    }

    /// Leaves the app in front. It is paused and stays where it is.
    func showHome() {
        guard inApp else { return go(.home) }
        let site = showsGallery ? Sites.shared.all.first(where: \.isGallery) : Sites.shared[store.current?.site]
        if bar.section != .home { go(.home) }
        showsGallery = false
        store.show(nil)
        cover()
        bar.small = false
        bar.trouble = nil
        grow(site, opening: false)
        UIAccessibility.post(notification: .screenChanged, argument: nil)
    }
    func goBack() {
        guard let app = store.current else { return showHome() }
        let page = app.page
        if page.returnFromProblem() { return refreshNotice() }
        if page.canGoBack { page.forgetProblem(); web.goBack() } else if app.pages.count > 1 { store.pop(page); showCurrent() } else { showHome() }
    }
    func reload() { store.page?.reload(); refreshNotice() }
    /// The first page of the app in front.
    func openStart() { store.page?.openStart(); refreshNotice() }
    func pausePages() { store.page?.live?.web.pauseAllMediaPlayback(completionHandler: nil) }

    // MARK: Growing and shrinking

    /// The page is full size at once and only its visible part grows, so nothing is laid out again while it moves.
    private func grow(_ site: Site?, opening: Bool) {
        moving += 1
        let turn = moving, whole = view.bounds, still = UIAccessibility.isReduceMotionEnabled
        let place = IconPlaces.of(site?.id) ?? CGRect(x: whole.midX - 32, y: whole.maxY - 120, width: 64, height: 64), corner = place.width * 0.245
        stage.layer.removeAllAnimations()
        stage.layer.mask = nil
        stage.transform = .identity
        stage.alpha = 1
        stage.subviews.filter { $0 is UIImageView }.forEach { $0.removeFromSuperview() }
        let end = { [weak self] in
            guard let self, self.moving == turn else { return }
            self.stage.layer.mask = nil
            self.stage.subviews.filter { $0 is UIImageView }.forEach { $0.removeFromSuperview() }
            guard !self.inApp else { return }
            self.stage.isHidden = true
            self.gallery?.view.isHidden = true
            self.pages.subviews.forEach { $0.isHidden = true }
        }
        guard !still, view.window != nil, UIApplication.shared.applicationState != .background else {
            stage.alpha = opening ? 0 : 1
            UIView.animate(withDuration: 0.2) { self.stage.alpha = opening ? 1 : 0 } completion: { _ in end(); if self.moving == turn { self.stage.alpha = 1 } }
            return
        }
        let time = opening ? 0.5 : 0.4, curve = CAMediaTimingFunction(controlPoints: 0.22, 0.9, 0.26, 1)
        let mask = CAShapeLayer(), small = CGPath(roundedRect: place, cornerWidth: corner, cornerHeight: corner, transform: nil)
        let round = min(55, whole.width / 2), full = CGPath(roundedRect: whole.insetBy(dx: -1, dy: -1), cornerWidth: round, cornerHeight: round, transform: nil)
        mask.path = opening ? full : small
        stage.layer.mask = mask
        CATransaction.begin()
        CATransaction.setCompletionBlock(end)
        let move = CABasicAnimation(keyPath: "path")
        move.fromValue = opening ? small : full
        move.toValue = opening ? full : small
        move.duration = time
        move.timingFunction = curve
        mask.add(move, forKey: "path")
        CATransaction.commit()
        // The icon grows with it and gives way to the page.
        guard let site, let picture = AppLogo.picture(site) else { return }
        let side = max(whole.width, whole.height), big = CGRect(x: whole.midX - side / 2, y: whole.midY - side / 2, width: side, height: side)
        let icon = UIImageView(image: picture)
        icon.contentMode = .scaleAspectFill
        icon.frame = opening ? place : big
        icon.alpha = opening ? 1 : 0
        stage.addSubview(icon)
        UIView.animate(withDuration: time, delay: 0, usingSpringWithDamping: 1, initialSpringVelocity: 0.4) { icon.frame = opening ? big : place }
        UIView.animate(withDuration: time * (opening ? 0.6 : 0.5), delay: opening ? time * 0.15 : 0) { icon.alpha = opening ? 0 : 1 }
    }

    // MARK: The glass bar

    /// The height of the bar with the space below it, without the messages above it.
    func barMeasured(_ height: CGFloat) {
        let state: Int = !bar.inApp ? 0 : bar.small ? 2 : 1
        guard abs(barHeight[state] - height) > 0.5 else { return }
        barHeight[state] = height
        layoutPage()
    }
    private var barHeight: [CGFloat] = [96, 86, 58]
    func hideBar(_ hidden: Bool) {
        guard bar.hidden != hidden else { return }
        bar.hidden = hidden
        layoutPage()
    }
    func setSmall(_ small: Bool) {
        guard bar.small != small, store.page != nil, !UIAccessibility.isVoiceOverRunning || !small else { return }
        bar.small = small
        store.page?.lookAtTop()
        layoutPage()
    }
    /// The page fills the screen. These insets tell it which parts the bars cover, so its own bottom bar stays visible.
    private func layoutPage() {
        guard home != nil else { return }
        let safe = view.safeAreaInsets, room = bar.hidden ? 0 : max(0, barHeight[0] - safe.bottom), within = max(0, barHeight[1] - safe.bottom)
        for part in [home, files, settings] as [UIViewController] where part.additionalSafeAreaInsets.bottom != room { part.additionalSafeAreaInsets.bottom = room }
        for part in [notice, gallery] as [UIViewController?] { if let part, part.additionalSafeAreaInsets.bottom != within { part.additionalSafeAreaInsets.bottom = within } }
        guard let web = shown, store.page != nil else { return }
        let height = barHeight[bar.small ? 2 : 1]
        // Sideways, the page stays clear of the camera and the strips beside it take its color.
        let place = pages.bounds.inset(by: UIEdgeInsets(top: 0, left: safe.left, bottom: 0, right: safe.right))
        if web.frame != place { web.frame = place }
        colorPage()
        let now = UIEdgeInsets(top: safe.top, left: 0, bottom: height, right: 0)
        if web.obscuredContentInsets != now {
            web.scrollView.contentInsetAdjustmentBehavior = .never
            web.setMinimumViewportInset(UIEdgeInsets(top: safe.top, left: 0, bottom: min(barHeight[1], barHeight[2]), right: 0), maximumViewportInset: UIEdgeInsets(top: safe.top, left: 0, bottom: max(barHeight[1], barHeight[2]), right: 0))
            web.obscuredContentInsets = now
            // Without this, a page starts under the clock after a reload and jumps when the bars change.
            web.scrollView.contentInset = now
            web.scrollView.verticalScrollIndicatorInsets = UIEdgeInsets(top: safe.top, left: 0, bottom: height, right: 0)
        }
    }
    /// The area around the page and the clock above it follow the page's color.
    func colorPage() {
        pages.backgroundColor = store?.page == nil ? Theme.page : shown?.underPageBackgroundColor ?? Theme.page
        setNeedsStatusBarAppearanceUpdate()
    }
    @objc private func dragged(_ drag: UIPanGestureRecognizer) {
        let move = drag.translation(in: view)
        guard drag.state == .changed, abs(move.y) > 36, abs(move.y) > abs(move.x) * 1.5 else { return }
        setSmall(move.y < 0)
        store.page?.lookAtTop()  // something else is behind the clock now
        drag.setTranslation(.zero, in: view)
    }
    @objc private func swiped(_ drag: UIScreenEdgePanGestureRecognizer) {
        let way = drag.translation(in: view).x * (arabic ? -1 : 1), speed = drag.velocity(in: view).x * (arabic ? -1 : 1)
        switch drag.state {
        case .changed:
            guard !UIAccessibility.isReduceMotionEnabled else { return }
            let far = max(0, way), scale = 1 - min(0.12, far / 2600)
            stage.transform = CGAffineTransform(translationX: far * 0.4 * (arabic ? -1 : 1), y: 0).scaledBy(x: scale, y: scale)
        case .ended where way > 90 || speed > 500: goBack()
        case .ended, .cancelled, .failed: UIView.animate(withDuration: 0.3) { self.stage.transform = .identity }
        default: break
        }
    }
    func gestureRecognizerShouldBegin(_ gesture: UIGestureRecognizer) -> Bool {
        guard gesture === edge else { return true }
        if showsGallery { return gallery?.viewControllers.count == 1 }
        return store.page.map { !$0.canGoBack || $0.problem != nil } ?? false
    }
    func gestureRecognizer(_ one: UIGestureRecognizer, shouldRecognizeSimultaneouslyWith other: UIGestureRecognizer) -> Bool { one !== edge }

    // MARK: The Sukut control and other sheets

    func showSukut() {
        guard presentedViewController == nil else { return }
        setSmall(false)
        let page = store.page
        page?.live?.web.endEditing(true)
        let panel = PanelController(SukutPanel(sukut: sukut, sound: { page?.state ?? (Sukut.shared.isOn ? .idle : .off) }, work: { page?.live?.filter.workPer20ms ?? 0 }, page: page, browser: self))
        panel.shownPage = page
        Preferences.shared.hintSeen = true
        present(panel, animated: false)
    }
    func share() {
        guard let url = store.page?.url else { return }
        let sheet = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        sheet.popoverPresentationController?.sourceView = controls.view
        whenFree { [weak self] in self?.present(sheet, animated: true) }
    }
    /// One switch for every website. Turning it on also ends the exceptions that earlier versions allowed.
    func setAdBlocking(_ on: Bool) {
        let rules = AdRules.shared, live = store.pages.filter { $0.live != nil && $0.hasPage }, before = live.map { rules.isBlocking(on: $0.url) }
        rules.isOn = on
        if on { rules.allowed.forEach { rules.setBlocking(true, on: URL(string: "https://" + $0)) } }
        // Open pages load again, because the rules apply while a page loads.
        for (page, was) in zip(live, before) where was != rules.isBlocking(on: page.url) { page.reload() }
        refreshNotice()
    }
    func addToHome(_ site: Site) {
        Sites.shared.add(site)
        store.adopt(site)
        bar.say("checkmark", L("Added to Home", "أُضيف إلى الرئيسية"))
    }
    /// Takes an app from Home. "Undo" brings it back as it was.
    func remove(_ site: Site) {
        guard let place = Sites.shared.remove(site) else { return }
        bar.say("trash", L("\(isolated(site.name)) removed", "أُزيل \(isolated(site.name))"), undo: { withAnimation(.snappy) { Sites.shared.insert(site, at: place) } }) { [weak self] in
            guard Sites.shared[site.id] == nil else { return }
            self?.store.close(site)
            AppShelf.tidy()
        }
    }
    func signOut(then done: @escaping () -> Void) {
        store.closeAll()
        shown = nil
        WKWebsiteDataStore.default().removeData(ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast, completionHandler: done)
    }

    /// The tour lies above everything, so that Home can appear behind it.
    func showTour(step: Int = 0) {
        guard tour == nil else { return }
        let first = !Preferences.shared.introSeen && Sites.shared.isUntouched
        let screen = UIHostingController(rootView: IntroView(step: step, first: first) { [weak self] in self?.endTour() })
        pausePages()
        put(screen, in: view)
        screen.view.accessibilityViewIsModal = true
        screen.overrideUserInterfaceStyle = .dark
        tour = screen
        cover()
    }
    private func endTour() {
        guard let screen = tour else { return }
        tour = nil
        Preferences.shared.introSeen = true
        go(.home)
        bar.arrivals += 1
        UIView.animate(withDuration: UIAccessibility.isReduceMotionEnabled ? 0.2 : 0.45) { screen.view.alpha = 0 } completion: { [weak self] _ in
            screen.willMove(toParent: nil)
            screen.view.removeFromSuperview()
            screen.removeFromParent()
            guard let self, self.received.0 else { return }
            self.received.0 = false
            self.showFiles(self.received.1)
        }
    }

    // MARK: The person's own videos

    /// The Gallery opens like the other apps, with the same bar below it.
    @discardableResult func openGallery() -> GalleryController {
        let navigation: UINavigationController
        if let gallery { navigation = gallery } else {
            let screen = GalleryController()
            screen.chooseFile = { [weak self] in self?.chooseFile() }
            navigation = UINavigationController(rootViewController: screen)
            navigation.navigationBar.prefersLargeTitles = true
            addChild(navigation)
            fill(stage, with: navigation.view)
            navigation.didMove(toParent: self)
            gallery = navigation
        }
        let was = inApp
        store.show(nil)
        showsGallery = true
        bar.small = false
        navigation.view.isHidden = false
        notice.view.isHidden = true
        pages.subviews.forEach { $0.isHidden = true }
        stage.bringSubviewToFront(navigation.view)
        stage.isHidden = false
        cover()
        layoutPage()
        if !was { grow(Sites.shared.all.first(where: \.isGallery), opening: true) }
        UIAccessibility.post(notification: .screenChanged, argument: nil)
        return navigation.viewControllers[0] as! GalleryController
    }
    func chooseFile() {
        pausePages()
        let picker = UIDocumentPickerViewController(forOpeningContentTypes: [.movie, .audio], asCopy: true)
        picker.delegate = self
        present(picker, animated: true)
    }
    func documentPicker(_ picker: UIDocumentPickerViewController, didPickDocumentsAt urls: [URL]) {
        guard let url = urls.first else { return }
        whenFree { [weak self] in self?.present(VideoController(source: .file(url)), animated: true) }
    }
    /// Presents once the screen before it has closed. Two at the same time would lose the second.
    private func whenFree(tries: Int = 40, _ action: @escaping () -> Void) {
        if presentedViewController == nil || tries == 0 { return action() }
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) { [weak self] in self?.whenFree(tries: tries - 1, action) }
    }
    /// Screens with something the person was doing. A website that is being typed is one, too.
    private static func stays(_ screen: UIViewController) -> Bool {
        screen is FilesController || screen is VideoController || (screen as? UINavigationController)?.viewControllers.first is GalleryController
            || String(describing: type(of: screen)).hasPrefix("PresentationHostingController")
    }
    /// The page "Filter a file", with one of its files open if there is one.
    func showFiles(_ item: FileItem? = nil, tries: Int = 40) {
        pausePages()
        // Videos that are being picked for the list stay picked. The new file waits below.
        if bar.section == .files, !inApp, let above = presentedViewController, above is UIDocumentPickerViewController || ((above as? UINavigationController)?.viewControllers.first as? GalleryController)?.hasPicked == true { return files.show(item) }
        // Over a video or a sheet it opens on top, so nothing the person was doing is lost. Smaller sheets close first.
        var base: UIViewController = self
        while let next = base.presentedViewController, !(base is FilesController), !next.isBeingDismissed, Self.stays(next) { base = next }
        (base as? VideoController)?.video.player.pause()
        let show = { [weak self, weak base] in
            guard let self, let base else { return }
            if base === self {
                if self.inApp { self.showHome() }
                self.go(.files)
                return self.files.show(item)
            }
            if let files = base as? FilesController { return files.show(item) }
            let files = FilesController(embedded: false)
            files.show(item)
            base.present(files, animated: true)
        }
        // A sheet that is closing by itself is waited for: closing it again would close the page below it.
        if base.presentedViewController?.isBeingDismissed == true, tries > 0 {
            return DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) { [weak self] in self?.showFiles(item, tries: tries - 1) }
        }
        let above = base.presentedViewController
        let picking = base is FilesController && (above is UIDocumentPickerViewController || ((above as? UINavigationController)?.viewControllers.first as? GalleryController)?.hasPicked == true)
        if base.presentedViewController == nil || picking { show() } else { base.dismiss(animated: false, completion: show) }
    }
    /// Videos and recordings that another app hands over. iOS puts a copy into Sukut's inbox, which moves to the
    /// temporary folder and is deleted when the file leaves the list.
    func receive(_ urls: [URL]) {
        let files = FileManager.default
        // iOS also offers Sukut in Sukut's own share sheet. Such a copy is already in the list.
        func size(_ url: URL) -> Int { (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? -1 }
        let copies = FilesController.handsOver ? FileList.shared.items.compactMap(\.copy).map(size) : []
        let urls = urls.filter { url in
            guard Inbox.has(url), copies.contains(size(url)) else { return true }
            try? files.removeItem(at: url)
            return false
        }
        let places = urls.filter(\.isFileURL).compactMap { url -> URL? in
            let folder = files.temporaryDirectory.appendingPathComponent(UUID().uuidString, isDirectory: true), place = folder.appendingPathComponent(url.lastPathComponent)
            let access = url.startAccessingSecurityScopedResource()
            defer { if access { url.stopAccessingSecurityScopedResource() } }
            do {
                try files.createDirectory(at: folder, withIntermediateDirectories: true)
                if Inbox.has(url) { try files.moveItem(at: url, to: place) } else { try files.copyItem(at: url, to: place) }
                return place
            } catch {
                try? files.removeItem(at: folder)
                return nil
            }
        }
        if places.count < urls.count {
            let one = urls.count - places.count == 1
            let alert = UIAlertController(title: one ? L("Couldn’t receive the file", "تعذّر استلام الملف") : L("Some files couldn’t be received", "تعذّر استلام بعض الملفات"),
                                          message: L("Try sharing again. If that doesn’t help, check the free space on this iPhone.", "حاول المشاركة مرة أخرى. إذا لم ينجح ذلك، فتحقّق من المساحة الفارغة في هذا الـ iPhone."), preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: L("OK", "حسنًا"), style: .default))
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) { [weak self] in
                var top: UIViewController? = self
                while let next = top?.presentedViewController { top = next }
                top?.present(alert, animated: true)
            }
        }
        guard !places.isEmpty else { return }
        let new = FileList.shared.add(places.map { .file($0) }), item = new.count == 1 ? new.first : nil
        if Preferences.shared.introSeen { showFiles(item) } else { received = (true, item) }
    }
}

/// Where the icons on Home are on the screen, for apps that grow out of them.
@MainActor enum IconPlaces {
    private static var places: [UUID: CGRect] = [:]
    static func set(_ id: UUID, _ place: CGRect) { places[id] = place }
    static func of(_ id: UUID?) -> CGRect? { id.flatMap { places[$0] }.flatMap { $0.width > 1 ? $0 : nil } }
}

/// What the bar shows, and what it needs to know about the space around it.
@MainActor @Observable final class BarModel {
    var section = Place.home
    var inApp = false
    var small = false
    /// The editor of one file has its own buttons at this place.
    var hidden = false
    /// Apps on Home are being arranged.
    var editing = false
    var bottom: CGFloat = 0
    var sides: CGFloat = 0
    /// Counts up when the tour ends and the apps arrive on Home.
    var arrivals = 0
    /// A page whose sound stays muted, and whether the person has closed the message about it.
    var trouble: AppPage.ID?
    /// Websites the person did not want on Home.
    var declined: Set<String> = []

    struct Word: Equatable {
        let id = UUID()
        let symbol: String, text: String
        var undo: (() -> Void)?
        static func == (a: Word, b: Word) -> Bool { a.id == b.id }
    }
    private(set) var word: Word?
    @ObservationIgnored private var ending: Task<Void, Never>?
    @ObservationIgnored private var after: (() -> Void)?

    /// A short message above the bar, with Undo where something can be brought back.
    func say(_ symbol: String, _ text: String, undo: (() -> Void)? = nil, after: (() -> Void)? = nil) {
        finish()
        self.after = after
        word = Word(symbol: symbol, text: text, undo: undo)
        AccessibilityNotification.Announcement(text).post()
        let time: Double = undo == nil ? 2.4 : UIAccessibility.isVoiceOverRunning ? 12 : 5.5
        ending = Task { [weak self] in try? await Task.sleep(for: .seconds(time)); if !Task.isCancelled { self?.finish() } }
    }
    /// Undo was used, so nothing is left to do.
    func forget() { after = nil; finish() }
    func finish() {
        ending?.cancel()
        word = nil
        let last = after
        after = nil
        last?()
    }
    /// The parts of the bar that take touches. Everything else belongs to what lies below.
    @ObservationIgnored var touches: [String: CGRect] = [:]
}

/// Holds the bar above everything and lets touches beside it through.
private final class PassingView: UIView {
    private let model: BarModel
    init(model: BarModel) { self.model = model; super.init(frame: .zero) }
    required init?(coder: NSCoder) { fatalError() }
    /// A video in full screen takes the bar away and brings it back without a new place, so the last one must stay known.
    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        model.touches.contains { part, place in !(part == "bar" && model.hidden) && !place.isEmpty && place.insetBy(dx: -4, dy: -4).contains(point) }
    }
}
