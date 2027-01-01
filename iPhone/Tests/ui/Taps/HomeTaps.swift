import XCTest

final class HomeTaps: Taps {
    private func tile(_ name: String) -> XCUIElement { app.buttons["app-" + name] }
    private let look = "127.0.0.1:8765/look.html"

    /// Off is remembered, and Home offers one tap to turn Sukut on again.
    func testModeAndOffAreRemembered() {
        start()
        visit(look)
        sukut.tap()
        wait(strict)
        strict.tap()
        off.tap()
        until("off is chosen") { self.off.isSelected }
        picture("panel-off")
        closePanel.tap()
        until("the control closed") { !self.strict.exists }
        XCTAssertTrue(says(T("Sukut is off", "سُكوت متوقّف")))
        app.terminate()
        start(on: false)
        let on = app.buttons["turn-on"]
        wait(on)
        picture("home-off")
        on.tap()
        until("it is on") { !on.exists }
        app.terminate()
        start(on: false)
        wait(home)
        XCTAssertFalse(on.exists)
        visit(look)
        XCTAssertTrue(says(T("Strict", "صارم")), "\(String(describing: sukut.value))")
        sukut.tap()
        app.buttons[T("Music Filter", "مرشّح الموسيقى")].tap()
        until("Music Filter") { self.app.buttons[self.T("Music Filter", "مرشّح الموسيقى")].isSelected }
    }

    /// The known apps need one tap each. Removing offers Undo.
    func testAddRemoveUndo() {
        startFresh()
        wait(app.buttons["intro-skip"])
        app.buttons["intro-skip"].tap()
        start()
        wait(tile("youtube"))
        app.buttons["add-website"].tap()
        let offer = app.buttons["offer-twitch"]
        wait(offer)
        picture("add")
        offer.tap()
        app.buttons["offer-x"].tap()
        until("both are chosen") { offer.isSelected && self.app.buttons["offer-x"].isSelected }
        app.buttons["offer-x"].tap()  // a tap too much is taken back
        until("one is chosen") { !self.app.buttons["offer-x"].isSelected }
        app.buttons[T("Done", "تم")].firstMatch.tap()
        wait(tile("twitch"))
        XCTAssertFalse(tile("x").exists)
        tile("twitch").press(forDuration: 1)
        let minus = app.buttons["remove-twitch"], done = app.buttons["done-editing"]
        if !minus.waitForExistence(timeout: 3) { XCTAssertTrue(done.exists, "holding an app does not arrange") }
        picture("home-edit")
        tile("twitch").coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: arabic ? tile("twitch").frame.width - 12 : 12, dy: 6)).tap()
        until("it is gone") { !self.tile("twitch").exists }
        let undo = app.buttons["undo"]
        wait(undo)
        picture("home-undo")
        undo.tap()
        wait(tile("twitch"))
        // Dragging changes the order.
        tile("twitch").press(forDuration: 0.4, thenDragTo: tile("youtube"))
        until("it is the first one") { self.arabic ? self.tile("twitch").frame.minX > self.tile("youtube").frame.minX : self.tile("twitch").frame.minX < self.tile("youtube").frame.minX }
        // A tap changes the name.
        tile("twitch").tap()
        let name = app.textFields["site-name"]
        wait(name)
        name.tap()
        name.typeText(" 2")
        picture("site-editor")
        app.buttons[T("Save", "حفظ")].tap()
        until("the new name") { self.tile("twitch").label.hasSuffix(" 2") }
        done.tap()
        until("arranging is over") { !done.exists }
        app.terminate()
        start()
        wait(tile("twitch"))
        XCTAssertTrue(tile("twitch").label.hasSuffix(" 2"))
        app.buttons["tab-settings"].tap()
        reveal(app.buttons["edit-apps"])
        app.buttons["edit-apps"].tap()
        wait(done)
        tile("twitch").tap()
        wait(app.buttons["site-remove"])
        app.buttons["site-remove"].tap()
        until("it is gone again") { !self.tile("twitch").exists }
        app.terminate()
        start()
        wait(tile("youtube"))
        XCTAssertFalse(tile("twitch").exists)
    }

    /// Any website: open it, add it with one tap, and find it again where it was left, also after Sukut was closed.
    func testAddWebsiteAndKeepItsPlace() {
        start()
        wait(home)
        if tile("127.0.0.1").exists { removeLocal() }
        visit(look)
        wait(app.webViews.staticTexts["A long page"])
        let add = app.buttons["add-to-home"]
        wait(add)
        picture("add-offer")
        add.tap()
        until("the offer is gone") { !add.exists }
        let next = app.webViews.links["Next page"]
        for _ in 0..<14 where !(next.exists && next.isHittable) { app.webViews.firstMatch.swipeUp(velocity: .fast) }
        next.tap()
        wait(app.webViews.staticTexts["webm"])
        app.webViews.firstMatch.swipeDown()
        until("the bar is back") { self.app.buttons["app-home"].exists }
        app.buttons["app-home"].tap()
        wait(tile("127.0.0.1"))
        picture("home-website")
        tile("127.0.0.1").tap()
        wait(app.webViews.staticTexts["webm"])
        app.buttons["app-home"].tap()
        until("Home") { self.home.isHittable }
        app.terminate()
        start()
        wait(tile("127.0.0.1"))
        tile("127.0.0.1").tap()
        wait(app.webViews.staticTexts["webm"])
        XCTAssertFalse(add.exists, "it is offered again")
        // Its history came back, too, and Back on its first page leads Home.
        back.tap()
        wait(app.webViews.staticTexts["A long page"])
        until("the first page") { !self.app.webViews.staticTexts["webm"].exists }
        back.tap()
        until("Home") { self.home.isHittable }
        removeLocal()
    }
    private func removeLocal() {
        tile("127.0.0.1").press(forDuration: 1)
        wait(app.buttons["done-editing"])
        tile("127.0.0.1").tap()
        wait(app.buttons["site-remove"])
        app.buttons["site-remove"].tap()
        until("it is gone") { !self.tile("127.0.0.1").exists }
        app.buttons["done-editing"].tap()
    }

    /// A pasted address with a mistake is never sent to a search engine.
    func testWrongAddressIsNotSearched() {
        start()
        app.buttons["add-website"].tap()
        let field = app.textFields["website-field"]
        wait(field)
        field.tap()
        field.typeText("https://bad host/a?token=1\n")
        wait(app.staticTexts[T("Check the address and try again.", "تحقّق من العنوان وأعد المحاولة.")])
        XCTAssertFalse(sukut.exists, "something was opened")
    }
}
