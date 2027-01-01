import XCTest

/// Drives the installed app with real taps and swipes. Texts come from the language under test, so both languages run the same steps.
class Taps: XCTestCase {
    let app = XCUIApplication(bundleIdentifier: "io.github.altarafiya.Sukut.browser")
    var arabic: Bool { ProcessInfo.processInfo.environment["SUKUT_LANGUAGE"] == "ar" }
    func T(_ english: String, _ arabicText: String) -> String { arabic ? arabicText : english }
    let page = "http://127.0.0.1:8765/index.html?kind=webm"

    override func setUp() { continueAfterFailure = false; XCUIDevice.shared.orientation = .portrait }

    /// `on: false` leaves Sukut as it was the last time, to test what it remembers.
    func start(_ more: [String] = [], on: Bool = true) {
        app.launchArguments = ["-AppleLanguages", arabic ? "(ar)" : "(en)", "-AppleLocale", arabic ? "ar_SA" : "en_US", "-introSeen", "YES", "-hintSeen", "YES"] + (on ? ["-on", "YES"] : []) + more
        app.launch()
    }
    func picture(_ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        shot.name = name + (arabic ? "-ar" : "-en")
        shot.lifetime = .keepAlways
        add(shot)
    }
    func wait(_ element: XCUIElement, _ seconds: Double = 8, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(element.waitForExistence(timeout: seconds), "missing: \(element)", file: file, line: line)
    }
    /// Settings and long lists scroll below the bar, where a tap would reach the bar.
    func reveal(_ element: XCUIElement, line: UInt = #line) {
        for _ in 0..<8 where !(element.exists && element.isHittable && element.frame.maxY < app.frame.height - 100) { app.swipeUp(velocity: .slow); usleep(400_000) }
        XCTAssertTrue(element.exists && element.isHittable, "can't reach \(element)", line: line)
    }
    /// Waits until something becomes true, because sound states change by themselves.
    func until(_ what: String, _ seconds: Double = 15, file: StaticString = #filePath, line: UInt = #line, _ test: () -> Bool) {
        let end = Date().addingTimeInterval(seconds)
        while Date() < end { if test() { return }; usleep(200_000) }
        XCTFail("never happened: \(what)", file: file, line: line)
    }
    var sukut: XCUIElement { app.buttons["sukut-button"] }
    var home: XCUIElement { app.buttons["tab-home"] }
    var back: XCUIElement { app.buttons["app-back"] }
    var strict: XCUIElement { app.buttons[T("Strict", "صارم")] }
    var off: XCUIElement { app.buttons[T("Off", "إيقاف")] }
    var closePanel: XCUIElement { app.buttons["close-panel"] }
    let filtering = ProcessInfo.processInfo.environment["SUKUT_LANGUAGE"] == "ar" ? "تُزال الموسيقى الآن" : "Music is being removed"
    /// What the س says about the sound.
    func says(_ text: String) -> Bool { (sukut.value as? String)?.contains(text) == true }

    /// Leaves the app in front, and opens a website through "Add".
    func visit(_ address: String, line: UInt = #line) {
        if app.buttons["app-home"].exists { app.buttons["app-home"].tap() }
        let add = app.buttons["add-website"], field = app.textFields["website-field"]
        until("Home") { add.exists && add.isHittable }
        add.tap()
        wait(field, line: line)
        field.tap()
        field.typeText(address + "\n")
        wait(sukut, line: line)
    }
    /// An installation without choices. Needs a Debug build.
    func startFresh() {
        app.launchArguments = ["-AppleLanguages", arabic ? "(ar)" : "(en)", "-AppleLocale", arabic ? "ar_SA" : "en_US", "-fresh", "YES"]
        app.launch()
    }
}
