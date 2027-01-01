import XCTest

/// The tour of a new installation. These need a Debug build, because they begin without any choices.
final class TourTaps: Taps {
    private var next: XCUIElement { app.buttons["intro-next"] }
    private var title: String { app.staticTexts["intro-title"].firstMatch.exists ? app.staticTexts["intro-title"].firstMatch.label : "" }
    private var apps: [String] { app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'app-'")).allElementsBoundByIndex.map(\.identifier) }

    /// Looks at once, because the first picture lasts only three seconds.
    private func begun() { until("the tour") { self.app.buttons["intro-skip"].exists } }
    /// "Continue" comes when the first page's picture has ended.
    private func opened() { wait(app.buttons["intro-skip"]); until("Continue can be used", 6) { self.next.exists && self.next.isEnabled && self.next.isHittable } }

    /// "Continue" is missing only during the first picture. After that nothing but "Continue", always at the same place, leads to a complete Home.
    func testOnlyContinue() {
        startFresh()
        begun()
        // With Reduce Motion there is no picture to wait for.
        XCTAssertEqual(next.exists, UIAccessibility.isReduceMotionEnabled, "Continue during the first picture")
        XCTAssertTrue(app.buttons["intro-skip"].isHittable)
        opened()
        sleep(1)
        let place = next.frame
        XCTAssertGreaterThanOrEqual(place.height, 44)
        var seen: [String] = []
        for page in 1...5 {
            XCTAssertTrue(next.isEnabled, "page \(page)")
            XCTAssertEqual(next.frame.midY, place.midY, accuracy: 1, "it moved on page \(page)")
            XCTAssertEqual(next.label, page == 5 ? T("Start", "ابدأ") : T("Continue", "متابعة"))
            seen.append(title)
            picture("tour-\(page)")
            next.tap()
            if page < 5 { until("page \(page + 1)", 3) { self.title != seen.last && !self.title.isEmpty } }
        }
        XCTAssertEqual(Set(seen).count, 5, "\(seen)")
        until("the tour is over") { !self.next.exists && self.home.isHittable }
        picture("tour-home")
        XCTAssertEqual(apps, ["app-youtube", "app-instagram", "app-tiktok", "app-gallery"])
        XCTAssertFalse(app.buttons["turn-on"].exists, "Sukut is off")
        app.buttons["app-gallery"].tap()
        until("Music Filter is on") { self.says(self.T("Music Filter", "مرشّح الموسيقى")) }
        // It does not come a second time.
        app.terminate()
        app.launchArguments = Array(app.launchArguments.dropLast(2))
        app.launch()
        wait(home)
        XCTAssertFalse(next.exists)
    }

    /// Taps as fast as they come, without looking. Those during the first picture do nothing.
    func testContinueWithoutWaiting() {
        startFresh()
        opened()
        sleep(1)
        let spot = app.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: next.frame.midX, dy: next.frame.midY)), first = title
        // Once more from the beginning, now that its place is known.
        startFresh()
        begun()
        if !UIAccessibility.isReduceMotionEnabled { spot.tap(); XCTAssertEqual(title, first) }
        opened()
        for _ in 1...5 { spot.tap() }
        until("Home", 6) { !self.next.exists && self.home.isHittable }
        XCTAssertEqual(apps.count, 4)
    }

    /// Every page plays by itself. What is tried there does not change Sukut, and the chosen apps become Home.
    func testWatchingAndChoosing() {
        startFresh()
        opened()
        next.tap()
        sleep(4)
        picture("tour-played-2")
        next.tap()
        let strict = app.buttons["tour-mode-strict"]
        until("the modes open by themselves") { strict.exists && strict.isEnabled }
        strict.tap()
        until("strict") { strict.isSelected }
        sleep(3)
        XCTAssertTrue(strict.isSelected, "the picture went on after a choice")
        picture("tour-played-3")
        next.tap()
        sleep(6)
        picture("tour-played-4")
        next.tap()
        let tiktok = app.buttons["tour-app-tiktok"], x = app.buttons["tour-app-x"]
        until("the apps") { x.exists && x.isHittable && tiktok.isSelected && !x.isSelected }
        sleep(1)
        tiktok.tap()
        x.tap()
        until("picked") { x.isSelected && !tiktok.isSelected }
        picture("tour-played-5")
        next.tap()
        until("Home") { !self.next.exists && self.home.isHittable }
        XCTAssertEqual(Set(apps), ["app-youtube", "app-instagram", "app-x", "app-gallery"])
        app.buttons["app-gallery"].tap()
        until("Music Filter is still chosen") { self.says(self.T("Music Filter", "مرشّح الموسيقى")) }
    }

    func testBackAndSkip() {
        startFresh()
        begun()
        XCTAssertFalse(app.buttons["intro-back"].exists && app.buttons["intro-back"].isEnabled, "Back on the first page")
        opened()
        let first = title
        next.tap()
        until("the second page") { self.title != first }
        app.buttons["intro-back"].tap()
        until("the first page") { self.title == first }
        XCTAssertTrue(next.isEnabled, "it waits a second time")
        app.buttons["intro-skip"].tap()
        until("Home") { !self.next.exists && self.home.isHittable }
        XCTAssertEqual(apps, ["app-youtube", "app-instagram", "app-tiktok", "app-gallery"])
    }

    /// Someone who already has apps keeps them, also when the tour is taken again.
    func testTourKeepsHome() {
        start()
        wait(home)
        let before = apps
        app.buttons["tab-settings"].tap()
        let again = app.buttons["show-intro"]
        reveal(again)
        again.tap()
        opened()
        for _ in 1...5 { wait(next); next.tap(); usleep(500_000) }
        until("Home") { !self.next.exists && self.home.isHittable }
        XCTAssertEqual(Array(apps.prefix(before.count)), before)
    }
}
