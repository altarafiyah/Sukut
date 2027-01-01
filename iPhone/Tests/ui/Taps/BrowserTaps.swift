import XCTest

final class BrowserTaps: Taps {
    private func openPage(_ address: String = "127.0.0.1:8765/index.html?kind=webm") {
        start(["-mode", "0"])
        visit("http://" + address)
    }
    private func action(_ id: String) {
        sukut.tap()
        let button = app.buttons[id].exists ? app.buttons[id] : app.descendants(matching: .any)[id].firstMatch
        wait(button)
        sleep(1)
        button.tap()
    }
    private var panelSays: String { app.descendants(matching: .any)["sound-state"].firstMatch.label }

    /// Plays a page and checks that the س tells the truth: filtering, then off, then filtering again.
    func testPageIsFilteredAndHonest() {
        openPage()
        wait(app.webViews.firstMatch)
        XCTAssertTrue(says(T("Sukut is on", "سُكوت يعمل")))
        let player = app.webViews.otherElements.matching(NSPredicate(format: "value CONTAINS[c] 'second' OR value CONTAINS 'ثاني' OR value CONTAINS 'ثوان'")).firstMatch
        wait(player)
        player.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        until("filtering is shown") { self.says(self.filtering) }
        picture("page-filtering")
        sukut.tap()
        wait(strict)
        until("the control says it, too") { self.panelSays.contains(self.filtering) }
        picture("panel-filtering")
        off.tap()
        until("off is shown") { self.panelSays.contains(self.T("Sukut is off", "سُكوت متوقّف")) && self.panelSays.contains(self.T("original sound", "الصوت الأصلي")) }
        picture("panel-off")
        strict.tap()
        until("filtering is shown again") { self.strict.isSelected && self.panelSays.contains(self.filtering) }
        app.buttons[T("Custom Mix", "مزج مخصّص")].tap()
        wait(app.sliders.firstMatch)
        sleep(1)
        app.sliders.firstMatch.adjust(toNormalizedSliderPosition: 0.9)
        picture("panel-custom")
        closePanel.tap()
        until("still filtering after the control closed") { self.says(self.filtering) && self.says(self.T("Custom Mix", "مزج مخصّص")) }
        until("the control closed") { !self.strict.exists }
        // Holding the letter does the same as Off.
        sukut.press(forDuration: 1)
        until("off after holding") { self.says(self.T("Sukut is off", "سُكوت متوقّف")) }
        picture("page-held-off")
        XCTAssertFalse(strict.exists, "holding opened the control as well")
        sukut.press(forDuration: 1)
        until("on after holding again") { self.says(self.filtering) }
    }

    /// The control closes with a tap beside it, too.
    func testPanelClosesBesideIt() {
        openPage("127.0.0.1:8765/look.html")
        for way in ["beside", "pull"] {
            sukut.tap()
            wait(strict)
            sleep(1)
            if way == "beside" { app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.2)).tap() } else {
                let from = app.descendants(matching: .any)["sound-state"].firstMatch.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5))
                from.press(forDuration: 0.05, thenDragTo: from.withOffset(CGVector(dx: 0, dy: 260)))
            }
            until("it closed: " + way) { !self.strict.exists && self.sukut.isHittable }
        }
    }

    func testBarShrinksAndReturns() {
        openPage("127.0.0.1:8765/look.html?look=bright")
        wait(app.webViews.staticTexts["A long page"])
        XCTAssertTrue(app.webViews.staticTexts["Page home"].isHittable, "the page's own bar is hidden behind Sukut's")
        picture("bar-open")
        app.webViews.firstMatch.swipeUp()
        until("the bar is small", 4) { !self.back.exists }
        XCTAssertTrue(sukut.isHittable)
        XCTAssertGreaterThanOrEqual(sukut.frame.height, 43.5)
        picture("bar-small")
        app.webViews.firstMatch.swipeDown()
        until("the bar returns", 4) { self.back.exists && self.back.isHittable }
        // The small letter opens the control as well.
        app.webViews.firstMatch.swipeUp()
        until("the bar is small again", 4) { !self.back.exists }
        sukut.tap()
        wait(strict)
    }

    /// A page keeps its place under the clock after a reload and on its first page.
    func testPageStaysBelowTheClock() {
        openPage("127.0.0.1:8765/look.html")
        let title = app.webViews.staticTexts["A long page"]
        wait(title)
        sleep(1)
        let place = title.frame.minY
        XCTAssertGreaterThan(place, 60, "behind the clock")
        for _ in 0..<2 {
            action("reload")
            sleep(2)
            XCTAssertEqual(title.frame.minY, place, accuracy: 1, "moved after a reload")
        }
    }

    /// Back goes through the pages, and from the first one Home. "Main page" leads to the start of the website.
    func testBackMainPageHome() {
        openPage("127.0.0.1:8765/look.html")
        let next = app.webViews.links["Next page"]
        for _ in 0..<14 where !(next.exists && next.isHittable) { app.webViews.firstMatch.swipeUp(velocity: .fast) }
        next.tap()
        wait(app.webViews.staticTexts["webm"])
        until("the whole bar") { self.back.exists }
        back.tap()
        wait(app.webViews.staticTexts["A long page"])
        app.webViews.firstMatch.swipeDown()
        until("the whole bar") { self.back.exists && self.back.isHittable }
        back.tap()
        until("Home") { self.home.isHittable && !self.sukut.exists }
    }

    /// A window that a page opens lies above it, and Back closes it.
    func testNewWindowLiesAbove() {
        openPage("127.0.0.1:8765/look.html")
        let link = app.webViews.links["New window"]
        for _ in 0..<14 where !(link.exists && link.isHittable) { app.webViews.firstMatch.swipeUp(velocity: .fast) }
        link.tap()
        wait(app.webViews.staticTexts["file"])
        until("the whole bar") { self.back.exists && self.back.isHittable }
        back.tap()
        wait(app.webViews.staticTexts["A long page"])
        XCTAssertFalse(app.webViews.staticTexts["file"].exists)
    }

    func testAnswersForMissingPages() {
        openPage("127.0.0.1:8799/")
        wait(app.staticTexts[T("The website didn’t answer", "لم يستجب الموقع")])
        picture("page-problem")
    }

    /// A page may ask, but it cannot trap the person in questions.
    func testPageQuestionsCanBeStopped() {
        openPage("127.0.0.1:8765/ask.html")
        app.webViews.buttons["Ask six times"].tap()
        let stop = app.alerts.buttons[T("Stop this page’s messages", "إيقاف رسائل هذه الصفحة")]
        for i in 1...3 {
            wait(app.alerts.staticTexts["Question \(i)"])
            XCTAssertFalse(stop.exists)
            app.alerts.buttons[T("OK", "حسنًا")].tap()
        }
        wait(app.alerts.staticTexts["Question 4"])
        picture("page-question")
        stop.tap()
        wait(app.webViews.staticTexts["Yes 3"])
        XCTAssertFalse(app.alerts.firstMatch.exists)
        // Another app opens only after a question, and never because the page alone wants it.
        app.webViews.buttons["Jump to an app"].tap()
        sleep(1)
        XCTAssertEqual(app.state, .runningForeground)
        app.webViews.links["Message link"].tap()
        let stay = app.alerts.buttons[T("Stay in Sukut", "البقاء في سُكوت")]
        wait(stay)
        picture("other-app")
        stay.tap()
        XCTAssertEqual(app.state, .runningForeground)
    }

    func testSideways() {
        openPage("127.0.0.1:8765/look.html?look=busy")
        wait(app.webViews.staticTexts["A long page"])
        defer { XCUIDevice.shared.orientation = .portrait }
        XCUIDevice.shared.orientation = .landscapeLeft
        until("rotated") { app.frame.width > app.frame.height && sukut.isHittable }
        sleep(1)
        picture("sideways-page")
        sukut.tap()
        wait(strict)
        sleep(1)
        XCTAssertTrue(strict.isHittable)
        picture("sideways-panel")
        closePanel.tap()
        until("the control closed") { !self.strict.exists }
        XCUIDevice.shared.orientation = .portrait
        until("upright") { self.app.frame.width < self.app.frame.height && self.sukut.isHittable }
        sleep(1)
        app.buttons["app-home"].tap()
        until("Home") { self.home.isHittable }
    }

    private func number(_ prefix: String) -> Int {
        let text = app.webViews.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", prefix)).firstMatch
        return Int(text.label.split(separator: " ").last ?? "") ?? -1
    }

    /// iOS shows page videos in its own full-screen player. The sound must go on and Sukut must still filter afterwards.
    func testPageVideoFullScreen() {
        openPage("127.0.0.1:8765/plays.html")
        wait(app.webViews.buttons["Play now"])
        app.webViews.buttons["Play now"].tap()
        until("plays") { number("at ") >= 1 }
        let before = number("at ")
        app.webViews.buttons["Fill the screen"].tap()
        let done = app.buttons.matching(NSPredicate(format: "identifier == 'AVFullScreenDismissButton' OR label IN %@", ["Close", "Done", "إغلاق", "تم"])).firstMatch
        sleep(4)
        if !(done.exists && done.isHittable) { app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7)).tap() }
        picture("page-full-screen")
        wait(done)
        // A television would play the original sound, so there must be no way to send the video there.
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label CONTAINS 'AirPlay' OR identifier CONTAINS 'AirPlay' OR identifier CONTAINS 'RoutePicker'")).firstMatch.exists, "AirPlay is offered")
        // Apple's player shows its own mute button. It must not bring the original sound back.
        // In the simulator the button only changes the volume.
        let mute = app.buttons["Mute/Unmute"]
        XCTAssertTrue(mute.exists, "no mute button to try")
        mute.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        sleep(1)
        if mute.exists && mute.isHittable { mute.press(forDuration: 1) }
        sleep(1)
        if !(done.exists && done.isHittable) { app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7)).tap() }
        done.tap()
        until("left") { app.webViews.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'left full screen' OR label BEGINSWITH 'paused'")).firstMatch.exists }
        XCTAssertGreaterThanOrEqual(number("at "), before + 3, "it stopped in full screen")
        XCTAssertLessThanOrEqual(number("original heard "), 60, "the original sound came back")
        app.webViews.buttons["Play now"].tap()
        until("filtered") { says(filtering) }
        wait(sukut)
    }

    func testStoppedPageIsHonest() {
        start(["-show", "crash", "-url", "http://127.0.0.1:8765/plays.html"])
        wait(app.webViews.buttons["Play now"])
        app.webViews.buttons["Play now"].tap()
        wait(app.staticTexts[T("This page stopped", "توقّفت هذه الصفحة")], 15)
        XCTAssertFalse(says(filtering))
        picture("page-stopped")
        app.buttons[T("Try again", "إعادة المحاولة")].firstMatch.tap()
        let play = app.webViews.buttons["Play now"]
        wait(play)
        play.tap()
        until("it plays and is filtered again") { says(filtering) }
        until("the video moves") { !app.webViews.staticTexts["at 0"].exists }
    }

    /// The pixel in the middle of the screen's width at a height, from 0 (black) to 255.
    private func brightness(at y: CGFloat, x: CGFloat = 0.5) -> Double {
        let image = XCUIScreen.main.screenshot().image.cgImage!, place = CGPoint(x: CGFloat(image.width) * x, y: CGFloat(image.height) * y)
        var pixel = [UInt8](repeating: 0, count: 4)
        let context = CGContext(data: &pixel, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        context.draw(image, in: CGRect(x: -place.x, y: place.y - CGFloat(image.height) + 1, width: CGFloat(image.width), height: CGFloat(image.height)))
        return 0.299 * Double(pixel[0]) + 0.587 * Double(pixel[1]) + 0.114 * Double(pixel[2])
    }
    /// The brightest and darkest pixel of the clock, which stands left of the camera.
    private func clock() -> (dark: Double, bright: Double) {
        let all = stride(from: 0.13, through: 0.25, by: 0.004).map { brightness(at: 0.0415, x: $0) }
        return (all.min()!, all.max()!)
    }

    /// A feed with a fixed height leaves no strip of another color when the bars shrink.
    func testFeedLeavesNoStrip() {
        openPage("127.0.0.1:8765/look.html?feed=1&unit=svh")
        wait(app.webViews.staticTexts["Part 1"])
        app.webViews.firstMatch.swipeUp()
        until("the bars are small") { !back.exists }
        wait(app.webViews.staticTexts["Part 2"])
        XCTAssertTrue(app.webViews.staticTexts["Part 2"].isHittable)
        until("filtering") { says(filtering) }
        picture("feed-small-bars")
    }

    /// An app behind Home is silent and does not play on. It stays where it was and can play again.
    func testHiddenAppIsSilent() {
        openPage("127.0.0.1:8765/plays.html")
        wait(app.webViews.buttons["Play now"])
        if app.buttons["add-to-home"].waitForExistence(timeout: 4) { app.buttons["add-to-home"].tap() }
        app.webViews.buttons["Play now"].tap()
        until("plays") { self.number("at ") >= 2 }
        until("filtered") { self.says(self.filtering) }
        app.buttons["app-home"].tap()
        let tile = app.buttons["app-127.0.0.1"]
        wait(tile)
        sleep(8)
        tile.tap()
        wait(app.webViews.buttons["Play now"])
        let stopped = number("paused at "), now = number("at ")
        XCTAssertGreaterThanOrEqual(stopped, 0, "the hidden page was never paused")
        XCTAssertLessThanOrEqual(now - stopped, 1, "it played on behind Home")
        app.webViews.buttons["Play now"].tap()
        until("plays again") { self.number("at ") >= now + 2 }
        until("filtered again") { self.says(self.filtering) }
    }

    func testManyAppsKeepFewPages() {
        start(["-show", "many"])
        let said = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'awake'")).firstMatch
        wait(said, 40)
        let words = said.label.split(separator: " "), awake = words.firstIndex { $0.hasPrefix("awake") }.flatMap { Int(words[$0 - 1]) } ?? 99
        XCTAssertLessThanOrEqual(awake, 2, said.label)
    }

    /// One switch for all websites. The page loads again at once.
    func testBlockAds() {
        openPage("127.0.0.1:8765/ads.html")
        wait(app.webViews.staticTexts["Not an ad"])
        until("ads are gone") { !self.app.webViews.staticTexts["Ad"].exists }
        action("panel-ads")
        until("ads are shown") { self.app.webViews.staticTexts["Ad"].exists }
        picture("ads-allowed")
        closePanel.tap()
        until("closed") { !self.strict.exists }
        action("panel-ads")
        until("ads are gone again") { !self.app.webViews.staticTexts["Ad"].exists }
    }

    /// Signing out removes what websites keep on the phone. The page counts its visits there.
    func testSignOutOfAllApps() {
        openPage("127.0.0.1:8765/plays.html")
        until("first visit") { self.number("visit ") >= 1 }
        let first = number("visit ")
        action("reload")
        until("second visit") { self.number("visit ") == first + 1 }
        app.buttons["app-home"].tap()
        until("Home") { self.home.isHittable }
        app.buttons["tab-settings"].tap()
        reveal(app.buttons["sign-out"])
        app.buttons["sign-out"].tap()
        let sure = app.buttons.matching(NSPredicate(format: "label == %@", T("Sign out", "تسجيل الخروج"))).firstMatch
        wait(sure)
        picture("sign-out")
        sure.tap()
        sleep(3)
        home.tap()
        visit("127.0.0.1:8765/plays.html")
        until("counted from one") { self.number("visit ") == 1 }
    }

    /// The clock stays readable over a black top bar on a white page, as YouTube has it.
    func testClockOverPageBars() {
        openPage("127.0.0.1:8765/look.html?look=bright&top=1")
        wait(app.webViews.staticTexts["A long page"])
        until("white clock on black") { let c = self.clock(); return c.dark < 60 && c.bright > 200 }
        picture("clock-black-bar")
        visit("127.0.0.1:8765/look.html?look=bright")
        wait(app.webViews.staticTexts["A long page"])
        until("black clock on white") { let c = self.clock(); return c.dark < 60 && c.bright > 200 && self.brightness(at: 0.0415, x: 0.08) > 200 }
        picture("clock-white-page")
    }

    /// A page that does not open covers the one before it. That one must not play on unseen, "Try again" must mean
    /// the new address, and Back must lead to the page before.
    func testFailedPageIsSilentAndTriedAgain() {
        openPage("127.0.0.1:8765/plays.html")
        let play = app.webViews.buttons["Play now"], problem = app.staticTexts[T("The website didn’t answer", "لم يستجب الموقع")]
        wait(play)
        play.tap()
        until("filtering is shown") { self.says(self.filtering) }
        app.webViews.links["Broken link"].tap()
        wait(problem, 15)
        picture("page-failed")
        XCTAssertFalse(play.exists, "the page before it can still be reached")
        until("nothing plays") { self.says(self.T("Sukut is on", "سُكوت يعمل")) }
        sleep(4)
        app.buttons[T("Try again", "إعادة المحاولة")].firstMatch.tap()
        sleep(3)
        XCTAssertTrue(problem.exists, "it opened another address")
        XCTAssertFalse(play.exists)
        back.tap()
        wait(play)
        XCTAssertGreaterThanOrEqual(number("paused at "), 0)
        XCTAssertLessThanOrEqual(abs(number("at ") - number("paused at ")), 1, "it played on behind the notice")
        XCTAssertFalse(problem.exists)
        play.tap()
        until("it plays and is filtered again") { self.says(self.filtering) }
    }

    /// Swiping from the edge goes back, from the right edge in Arabic. On the first page it leads Home.
    func testSwipeBack() {
        openPage("127.0.0.1:8765/ask.html")
        let link = app.webViews.links["Long page"]
        wait(link)
        link.tap()
        wait(app.webViews.staticTexts["A long page"])
        sleep(3)
        // The simulator accepts only a fast finger exactly from the edge. Apple's Safari behaves the same there.
        func swipe() {
            let from: CGFloat = arabic ? 1 : 0, to: CGFloat = arabic ? 0.2 : 0.8
            app.coordinate(withNormalizedOffset: CGVector(dx: from, dy: 0.5)).press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: to, dy: 0.5)), withVelocity: 2500, thenHoldForDuration: 0.05)
            sleep(2)
        }
        swipe()
        wait(app.webViews.buttons["Ask six times"])
        XCTAssertFalse(app.webViews.staticTexts["A long page"].exists)
        swipe()
        until("Home") { self.home.isHittable && !self.sukut.exists }
    }

    /// Everything must still answer after the phone was turned, also where the lights behind Home rest.
    func testTurningEverywhere() {
        start()
        for name in ["tab-files", "tab-settings", "tab-home"] {
            wait(app.buttons[name])
            app.buttons[name].tap()
            sleep(1)
            for way in [UIDeviceOrientation.landscapeLeft, .portrait] {
                XCUIDevice.shared.orientation = way
                sleep(2)
                let other = app.buttons[name == "tab-files" ? "tab-settings" : "tab-files"]
                other.tap()
                until("\(name) answers") { other.isSelected }
                app.buttons[name].tap()
                until("\(name) is back") { self.app.buttons[name].isSelected }
            }
        }
    }
}
