import XCTest

final class SettingsTaps: Taps {
    private func openSettings() {
        start()
        wait(home)
        app.buttons["tab-settings"].tap()
        wait(app.buttons["choose-icon"])
    }

    func testAppearanceAndIcons() {
        openSettings()
        picture("settings")
        for name in [T("Dark", "داكن"), T("Light", "فاتح"), T("System", "النظام")] {
            let button = app.buttons[name].firstMatch
            button.tap()
            until("appearance selected") { button.isSelected }
        }
        for name in [T("Large", "كبير"), T("Small", "صغير"), T("Medium", "متوسط")] {
            app.buttons[name].firstMatch.tap()
            until("size selected") { app.buttons[name].firstMatch.isSelected }
            home.tap()
            wait(app.buttons["add-website"])
            sleep(1)
            picture("home-size-" + name)
            app.buttons["tab-settings"].tap()
            wait(app.buttons["choose-icon"])
        }
        app.buttons["choose-icon"].tap()
        wait(app.buttons["design-pulse"])
        picture("icon-chooser")
        for mark in ["blue", "pulse", "soft", "wave", "wordmark", "gold"] {
            XCTAssertTrue(app.buttons["design-" + mark].exists)
        }
        for color in ["black", "graphite", "navy", "forest", "teal", "plum", "burgundy", "raspberry"] {
            XCTAssertTrue(app.buttons["color-" + color].exists)
        }
        let original = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'design-' AND selected == true")).firstMatch.identifier
        let other = original == "design-pulse" ? "design-blue" : "design-pulse"
        if app.buttons[other].isEnabled {
            for id in [other, original] {
                let button = app.buttons[id]
                button.tap()
                sleep(1)
                picture("icon-change")
                // iOS itself confirms the new icon, in the phone's language, with one button.
                let receipt = XCUIApplication(bundleIdentifier: "com.apple.springboard").alerts.firstMatch
                if receipt.waitForExistence(timeout: 4), receipt.buttons.count == 1 { receipt.buttons.firstMatch.tap() }
                until("chosen icon") { button.isSelected }
            }
        }
    }

    func testBlockAdsAndSignOut() {
        openSettings()
        let toggle = app.switches["block-ads"].firstMatch
        reveal(toggle)
        let before = toggle.value as? String
        toggle.tap()
        until("switch changed") { toggle.value as? String != before }
        toggle.tap()
        until("switch restored") { toggle.value as? String == before }
        let out = app.buttons["sign-out"]
        reveal(out)
        out.tap()
        let sure = app.buttons.matching(NSPredicate(format: "label == %@", T("Sign out", "تسجيل الخروج"))).firstMatch
        wait(sure)
        picture("sign-out")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.1)).tap()
        until("nothing happened") { !sure.exists }
    }

    func testHelpAndTour() {
        openSettings()
        let help = app.buttons["help"]
        reveal(help)
        help.tap()
        wait(app.staticTexts[T("No sound", "لا أسمع صوتًا")])
        picture("settings-help")
        app.navigationBars.buttons.firstMatch.tap()
        let tour = app.buttons["show-intro"]
        reveal(tour)
        tour.tap()
        let skip = app.buttons["intro-skip"]
        wait(skip)
        skip.tap()
        until("Home") { !skip.exists && home.isHittable }
    }

    /// The language is chosen in iPhone's own Settings, so the row has to lead there, and a language row has to
    /// be there also on an iPhone with one language (UIPrefersShowingLanguageSettings in Info.plist).
    func testLanguageLeadsToSettings() {
        openSettings()
        let row = app.buttons["language"]
        reveal(row)
        row.tap()
        let settings = XCUIApplication(bundleIdentifier: "com.apple.Preferences")
        XCTAssertTrue(settings.wait(for: .runningForeground, timeout: 10))
        // The simulator sometimes stops at the first page of Settings.
        let page = settings.navigationBars["Sukut"].firstMatch
        if !page.waitForExistence(timeout: 6) { app.activate(); wait(row); row.tap() }
        if !page.waitForExistence(timeout: 6) {
            let apps = settings.buttons["Apps"].firstMatch, sukutRow = settings.buttons["Sukut"].firstMatch
            for _ in 0..<8 where !apps.exists || !apps.isHittable { settings.swipeUp() }
            apps.tap()
            for _ in 0..<8 where !sukutRow.waitForExistence(timeout: 2) || !sukutRow.isHittable { settings.swipeUp() }
            sukutRow.tap()
        }
        let language = settings.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Language' OR label CONTAINS 'اللغة'")).firstMatch
        let found = language.waitForExistence(timeout: 8)
        picture("settings-of-iphone")
        XCTAssertTrue(found, "no language row in iPhone's Settings")
        app.activate()
        wait(row)
    }
}
