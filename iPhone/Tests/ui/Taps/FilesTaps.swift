import XCTest

/// "Filter a file": choosing, listening, settings, copies one after the other, and passing them on. Access to
/// Photos must already be allowed, and "On My iPhone" must hold a video named "sukut-sample.mov".
final class FilesTaps: Taps {
    private var rows: XCUIElementQuery { app.buttons.matching(identifier: "file-row") }
    private var filter: XCUIElement { app.buttons["filter-files"] }
    private var share: XCUIElement { app.buttons["share-files"] }
    private var stop: XCUIElement { app.buttons["stop-files"] }
    private func label(_ id: String) -> String { app.staticTexts[id].exists ? app.staticTexts[id].label : "" }

    private func open(_ screen: String, _ fixtures: [String], extra: [String] = []) {
        let tests = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        start(["-show", screen, "-wait", "0.5", "-mode", "music", "-file", fixtures.map { tests.appendingPathComponent($0).path }.joined(separator: "|")] + extra)
    }
    private func show(_ element: XCUIElement, line: UInt = #line) {
        let page = app.scrollViews["file-editor"]
        for _ in 0..<6 where !(element.exists && element.isHittable && element.frame.maxY < app.frame.height - 130) { page.swipeUp(velocity: .slow) }
        XCTAssertTrue(element.exists && element.isHittable, "can't reach \(element)", line: line)
    }
    private func row(_ text: String) -> XCUIElement { rows.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch }
    private var shareSheet: XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "identifier == 'ActivityListView' OR label CONTAINS %@ OR label CONTAINS %@", "Save to Files", "حفظ في")).firstMatch
    }

    /// Home, the empty page, and one file from Files, which opens at once.
    func testChooseFromFiles() {
        start()
        wait(home)
        app.buttons["tab-files"].tap()
        if app.buttons["clear-files"].waitForExistence(timeout: 2) {  // a finished copy of an earlier run is still there, as it should be
            app.buttons["clear-files"].tap()
            let delete = app.buttons[T("Delete", "حذف")].firstMatch
            if delete.waitForExistence(timeout: 3) { delete.tap() }
        }
        wait(app.staticTexts[T("Choose videos or recordings", "اختر مقاطع أو تسجيلات")])
        picture("files-start")
        app.buttons["files-choose"].tap()
        let file = app.cells.matching(NSPredicate(format: "label CONTAINS 'sukut-sample'")).firstMatch
        if !file.waitForExistence(timeout: 6) {
            for name in [T("Browse", "تصفح"), T("On My iPhone", "على الـ iPhone")] {
                let place = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", name)).firstMatch
                if place.waitForExistence(timeout: 4) { place.tap() }
            }
        }
        wait(file)
        file.tap()
        // Several files can be chosen, so iOS asks for a confirmation.
        let done = app.buttons.matching(NSPredicate(format: "label IN %@", ["Open", "Done", "فتح", "تم"])).firstMatch
        if done.waitForExistence(timeout: 3), done.isHittable { done.tap() }
        wait(app.scrollViews["file-editor"], 12)
        // While the page slides in, the list below still has the same button.
        until("the list is gone") { self.app.buttons.matching(identifier: "filter-files").count == 1 }
        until("the file is ready") { self.app.buttons["file-play"].isEnabled && self.app.buttons["file-play"].exists }
        XCTAssertTrue(filter.label.contains(T("Filter this file", "ترشيح هذا الملف")), filter.label)
        picture("files-one")
    }

    /// Listening before and after, cutting, all settings, and a copy that is passed on.
    func testOneFile() {
        open("file", ["videos/phone.mov"])
        let play = app.buttons["file-play"], compare = app.segmentedControls["compare"]
        until("ready") { play.exists && play.isEnabled }
        play.tap()
        until("filtering") { self.label("file-sound") == self.T("Music is being removed", "تُزال الموسيقى الآن") }
        compare.buttons[T("Original", "الأصل")].tap()
        until("the original") { self.label("file-sound") == self.T("You hear the original sound", "تسمع الصوت الأصلي") }
        picture("file-original")
        compare.buttons[T("Filtered", "بعد الترشيح")].tap()
        until("filtering again") { self.label("file-sound") == self.T("Music is being removed", "تُزال الموسيقى الآن") }
        play.tap()
        let strict = app.scrollViews["file-editor"].buttons[T("Strict", "صارم")]
        reveal(strict)
        strict.tap()
        until("strict") { strict.isSelected }
        let louder = app.switches["louder"]
        reveal(louder)
        louder.switches.firstMatch.exists ? louder.switches.firstMatch.tap() : louder.tap()
        wait(app.sliders["louder-level"])
        let start = app.sliders["trim-start"], end = app.sliders["trim-end"]
        reveal(end)
        let whole = end.value as? String
        end.adjust(toNormalizedSliderPosition: 0.6)
        until("the end moved") { end.value as? String != whole }
        let first = start.value as? String
        start.adjust(toNormalizedSliderPosition: 0.3)
        until("the start moved") { start.value as? String != first || self.app.buttons["trim-whole"].exists }
        picture("file-trim")
        let only = app.segmentedControls["save-as"]
        reveal(only)
        only.buttons[T("Sound only", "الصوت فقط")].tap()
        picture("file-settings")
        XCTAssertFalse(app.buttons["use-for-all"].exists, "one file has no others")
        filter.tap()
        wait(share, 40)
        XCTAssertFalse(filter.exists, "the finished copy could be made again without a change")
        picture("file-ready")
        // A change means that the copy no longer fits.
        only.buttons[T("Video", "مقطع مرئي")].tap()
        wait(filter)
        XCTAssertTrue(share.label.contains(T("earlier copy", "النسخة السابقة")), share.label)
        filter.tap()
        let replace = app.buttons[T("Replace", "استبدال")].firstMatch
        wait(replace)
        picture("file-replace")
        replace.tap()
        until("the new copy", 40) { !self.filter.exists && !self.stop.exists && self.share.exists }
        share.tap()
        wait(shareSheet, 12)
        picture("file-share")
    }

    /// Three files: the same settings for all, all in one go, a stop, a file that can't be opened, and clearing the list.
    func testManyFiles() {
        open("files", ["videos/steady.mp4", "videos/phone.mov", "videos/no-sound.mp4"])
        until("three files") { self.rows.count == 3 }
        until("the silent one says why") { self.row("no-sound").label.contains(self.T("no sound to filter", "صوت لترشيحه")) }
        XCTAssertTrue(filter.label.contains("2"), filter.label)
        picture("files-list")
        row("steady").tap()
        let editor = app.scrollViews["file-editor"]
        wait(editor)
        let strict = editor.buttons[T("Strict", "صارم")]
        until("ready") { self.app.buttons["file-play"].isEnabled }
        reveal(strict)
        strict.tap()
        let all = app.buttons["use-for-all"]
        reveal(all)
        all.tap()
        until("said so") { !all.isEnabled }
        picture("files-for-all")
        app.navigationBars.buttons.firstMatch.tap()
        until("both are strict") { self.row("steady").label.contains(self.T("Strict", "صارم")) && self.row("phone").label.contains(self.T("Strict", "صارم")) }
        filter.tap()
        wait(stop)
        picture("files-saving")
        stop.tap()
        until("stopped") { !self.stop.exists && self.filter.isHittable }
        filter.tap()
        until("both copies are ready", 60) { self.share.exists && !self.stop.exists && self.share.label.contains("2") }
        picture("files-ready")
        home.tap()
        until("the bar says so") { (self.app.buttons["tab-files"].value as? String) == self.T("Copy ready", "نسختك جاهزة") }
        picture("files-home")
        app.buttons["tab-files"].tap()
        until("the list is still there") { self.rows.count == 3 }
        share.tap()
        wait(shareSheet, 12)
        picture("files-share")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.12)).tap()
        for _ in 1...3 where !share.isHittable {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.55)).press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.98)))
            sleep(2)
        }
        app.buttons["clear-files"].tap()
        let delete = app.buttons[T("Delete", "حذف")].firstMatch
        wait(delete)
        picture("files-clear")
        delete.tap()
        wait(app.buttons["files-choose"])
    }

    /// Two videos from Gallery at once.
    func testChooseFromGallery() {
        open("files", [])
        let choose = app.buttons["files-gallery"]
        wait(choose)
        choose.tap()
        let cells = app.collectionViews.cells, add = app.buttons["add-videos"]
        wait(cells.firstMatch)
        XCTAssertFalse(add.isEnabled)
        let count = min(2, cells.count)
        for i in 0..<count { cells.element(boundBy: i).tap() }
        XCTAssertTrue(cells.element(boundBy: 0).isSelected)
        until("counted") { add.label.contains("\(count)") }
        picture("files-gallery")
        cells.element(boundBy: 0).tap()
        XCTAssertFalse(cells.element(boundBy: 0).isSelected)
        cells.element(boundBy: 0).tap()
        add.tap()
        until("in the list") { self.rows.count == count || self.app.scrollViews["file-editor"].exists }
        picture("files-from-gallery")
        if rows.count == count { rows.firstMatch.tap() }
        let play = app.buttons["file-play"]
        until("the video opens") { play.exists && play.isEnabled }
        play.tap()
        until("filtering") { [self.T("Music is being removed", "تُزال الموسيقى الآن"), self.T("Sukut can’t filter", "لا يستطيع")].contains { self.label("file-sound").hasPrefix($0) } }
    }

    /// iOS offers Sukut in Sukut's own share sheet, too. Nothing may close, and the copy may not be added a second time.
    func testSharingWithItself() {
        open("file", ["videos/phone.mov"])
        until("ready") { self.app.buttons["file-play"].exists && self.app.buttons["file-play"].isEnabled }
        filter.tap()
        wait(share, 40)
        share.tap()
        wait(shareSheet, 12)
        let me = app.cells.matching(NSPredicate(format: "label == 'Sukut' OR label == 'سُكوت'")).firstMatch
        wait(me)
        me.tap()
        sleep(4)
        XCTAssertTrue(share.exists && app.scrollViews["file-editor"].exists, "the page is gone")
        app.navigationBars.buttons.firstMatch.tap()
        until("the list") { self.rows.firstMatch.isHittable }
        XCTAssertEqual(rows.count, 1)
        XCTAssertTrue(row("phone").label.contains(T("Your copy is ready", "نسختك جاهزة")), row("phone").label)
    }

    /// Opens Apple's Files app and shares "sukut-sample.mov" with Sukut.
    private func shareFromFiles(_ turn: String) {
        let files = XCUIApplication(bundleIdentifier: "com.apple.DocumentsApp")
        files.launchArguments = ["-AppleLanguages", arabic ? "(ar)" : "(en)"]
        files.launch()
        let file = files.cells.matching(NSPredicate(format: "label CONTAINS 'sukut-sample'")).firstMatch
        if !file.waitForExistence(timeout: 6) {
            for name in [T("Browse", "تصفح"), T("On My iPhone", "على الـ iPhone")] {
                let place = files.descendants(matching: .any).matching(NSPredicate(format: "label == %@", name)).firstMatch
                if place.waitForExistence(timeout: 4) { place.tap() }
            }
        }
        wait(file)
        file.press(forDuration: 1.2)
        let share = files.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Share' OR label BEGINSWITH 'مشاركة'")).firstMatch
        wait(share)
        share.tap()
        let target = files.descendants(matching: .any).matching(NSPredicate(format: "(label CONTAINS 'Sukut' OR label CONTAINS 'سُكوت') AND NOT label CONTAINS 'Sukut-'")).firstMatch  // not a saved copy
        wait(target, 12)
        picture("files-hand-over-" + turn)
        target.tap()
        XCTAssertTrue(app.wait(for: .runningForeground, timeout: 10))
    }

    /// A file that arrives while an address is being typed opens above it. The words are still there afterwards.
    func testReceivingKeepsTheAddress() {
        start()
        app.buttons["add-website"].tap()
        let field = app.textFields["website-field"]
        wait(field); field.tap(); field.typeText("half typed")
        shareFromFiles("typing")
        until("the video opens in Sukut") { self.app.navigationBars.staticTexts.matching(NSPredicate(format: "label CONTAINS 'sukut-sample'")).firstMatch.exists }
        app.navigationBars.buttons.firstMatch.tap()
        wait(app.buttons["close-files"]); app.buttons["close-files"].tap()
        until("the words are still there") { field.exists && field.value as? String == "half typed" }
        picture("address-kept")
    }

    /// Files hands a video over with its share button, first while another file is open in Sukut, then while Sukut is closed.
    func testShareFromFilesApp() {
        open("file", ["videos/steady.mp4"])
        let play = app.buttons["file-play"], end = app.sliders["trim-end"]
        until("the first file") { play.exists && play.isEnabled }
        XCTAssertTrue((end.value as? String)?.contains("30") == true, "\(String(describing: end.value))")
        for turn in ["open", "closed"] {
            if turn == "closed" { app.terminate() }
            shareFromFiles(turn)
            until("the video opens in Sukut") { self.app.navigationBars.staticTexts.matching(NSPredicate(format: "label CONTAINS 'sukut-sample'")).firstMatch.exists && play.exists && play.isEnabled }
            until("it is this video and not the one before") { (end.value as? String)?.contains("20") == true }
            picture("files-handed-over-" + turn)
        }
    }
}
