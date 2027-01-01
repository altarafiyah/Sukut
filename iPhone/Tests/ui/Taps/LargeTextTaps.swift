import XCTest

/// The largest text size of iOS, scrolled to the end, where a screen is most likely to run out of room.
final class LargeTextTaps: Taps {
    private let largest = ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"]

    func testCloseWorksWhenThePanelIsScrolled() {
        start(["-show", "panel", "-url", "http://127.0.0.1:8765/look.html"] + largest)
        let close = closePanel
        wait(close, 15)
        picture("large-panel-top")
        for i in 1...4 { app.swipeUp(velocity: .slow); if i == 1 { picture("large-panel-middle") } }
        picture("large-panel-end")
        XCTAssertGreaterThanOrEqual(close.frame.height, 44)
        XCTAssertTrue(close.isHittable, "Close scrolled away")
        close.tap()
        until("the control is closed") { !close.exists }
    }
    func testIntroductionStaysBelowTheClock() {
        start(["-show", "intro"] + largest)
        until("Continue can be used") { self.app.buttons["intro-next"].exists && self.app.buttons["intro-next"].isEnabled }
        for page in 1...5 {
            picture("large-intro-\(page)")
            for _ in 1...3 { app.swipeUp(velocity: .slow) }
            picture("large-intro-\(page)-end")
            XCTAssertTrue(app.buttons["intro-next"].isHittable)
            app.buttons["intro-next"].tap()
        }
        until("the introduction is finished") { !app.buttons["intro-next"].exists }
    }
    /// The page "Filter a file", empty, with files, and one file down to its last choice.
    func testFilterAFile() {
        let videos = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent().appendingPathComponent("videos").path
        start(["-show", "files"] + largest)
        let choose = app.buttons["files-choose"]
        for _ in 1...4 where !(choose.exists && choose.isHittable) { app.swipeUp(velocity: .slow) }
        XCTAssertTrue(choose.isHittable)
        picture("large-files-start")
        start(["-show", "files", "-wait", "0.5", "-file", videos + "/phone.mov|" + videos + "/no-sound.mp4"] + largest)
        let row = app.buttons.matching(identifier: "file-row").firstMatch
        wait(row)
        picture("large-files-list")
        XCTAssertTrue(app.buttons["filter-files"].isHittable)
        row.tap()
        let page = app.scrollViews["file-editor"], last = app.segmentedControls["save-as"]
        wait(page)
        until("ready") { self.app.buttons["file-play"].isEnabled }
        picture("large-file-top")
        for i in 1...10 where !(last.exists && last.isHittable && last.frame.maxY < app.buttons["filter-files"].frame.minY) { page.swipeUp(velocity: .slow); if i == 2 { picture("large-file-middle") } }
        XCTAssertTrue(last.isHittable)
        picture("large-file-end")
    }
    func testHomeAndSettings() {
        start(largest)
        wait(app.buttons["add-website"])
        picture("large-home")
        XCTAssertTrue(app.buttons["app-youtube"].isHittable)
        app.buttons["tab-settings"].tap()
        wait(app.buttons["choose-icon"])
        picture("large-settings")
        reveal(app.buttons["help"])
        picture("large-settings-end")
    }
}
