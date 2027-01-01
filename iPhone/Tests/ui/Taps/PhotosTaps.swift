import XCTest

/// Photos access refused, and access to one video only, answered in iOS's own question.
/// These change the permission, and `testRefused` leaves it refused. To allow Photos again, run `testAllowed`.
final class PhotosTaps: Taps {
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    private func openGallery(answer: String) {
        app.resetAuthorizationStatus(for: .photos)
        start()
        let gallery = app.buttons["app-gallery"]
        wait(gallery)
        gallery.tap()
        let button = springboard.alerts.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", answer)).firstMatch
        wait(button, 15)
        picture("photos-question")
        button.tap()
    }
    func testAllowed() {
        openGallery(answer: "Allow Full")
        until("the videos are there") { app.collectionViews.cells.count > 1 }
        picture("photos-allowed")
    }
    func testRefused() {
        openGallery(answer: "Don")
        wait(app.staticTexts[T("Allow access to videos", "السماح بالوصول إلى مقاطع الفيديو")])
        picture("photos-refused")
        XCTAssertTrue(app.buttons[T("Open Settings", "فتح الإعدادات")].firstMatch.isHittable)
        XCTAssertEqual(app.collectionViews.cells.count, 0)
    }
    func testOneVideoOnly() {
        openGallery(answer: "Limit")
        let first = app.images.matching(NSPredicate(format: "label CONTAINS[c] 'video' OR label CONTAINS 'فيديو'")).firstMatch
        wait(first, 60)
        picture("photos-choose")
        first.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap(); sleep(1)
        picture("photos-chosen")
        let done = app.buttons.matching(NSPredicate(format: "label IN {'Done', 'Add', 'تم', 'إضافة'}")).firstMatch
        wait(done); done.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap(); sleep(3)
        picture("photos-one")
        XCTAssertEqual(app.collectionViews.cells.count, 1)
        XCTAssertTrue(app.navigationBars.buttons.matching(NSPredicate(format: "label CONTAINS %@ OR label CONTAINS %@", "hoose", "اختيار")).firstMatch.exists)
    }
}
