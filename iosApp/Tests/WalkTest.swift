import XCTest

/// Walks through the app in a simulated iPhone, against tools/fake_zf.py on this Mac. The pictures of the screens stay with the result.
final class WalkTest: XCTestCase {
    private let app = XCUIApplication()
    private let ios = XCUIApplication(bundleIdentifier: "com.apple.springboard") // the alerts of iOS belong to it

    private func find(_ name: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label == %@", name)).firstMatch
    }

    /// The Macs of GitHub are slow, so each step has a minute.
    private func see(_ name: String) {
        guard !find(name).waitForExistence(timeout: 60) else { return }
        shot("missing \(name)")
        XCTFail("\(name) is not on the screen:\n\(app.debugDescription)")
    }

    private func tap(_ name: String) {
        see(name)
        find(name).tap()
    }

    private func shot(_ name: String) {
        let picture = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        picture.name = name
        picture.lifetime = .keepAlways
        add(picture)
    }

    private func answer(_ button: String) {
        let there = ios.buttons[button]
        guard there.waitForExistence(timeout: 60) else { return XCTFail("iOS did not ask: \(button)") }
        there.tap()
    }

    func testFromTheCameraToAnEditedPhoto() {
        continueAfterFailure = false
        app.launch()
        see("Find cameras")
        shot("connect")

        // Without a camera the gallery shows the phone. There is nothing yet, so iOS must not ask for the photos.
        tap("Gallery")
        see("What you get from the camera comes here")
        XCTAssertFalse(ios.alerts.firstMatch.waitForExistence(timeout: 10), "iOS asks too early")
        tap("Connect")

        tap("192.168.1.10") // the example in the empty field
        app.typeText("127.0.0.1\n")
        see("Live picture. Tap to focus")
        sleep(3)
        shot("view")

        // Another app, and back
        XCUIDevice.shared.press(.home)
        sleep(20)
        app.activate()
        see("Live picture. Tap to focus")

        tap("Gallery")
        tap("DSC_0420.JPG")
        tap("Get")
        answer("Allow Full Access")
        see("On the phone")
        tap("Back")
        tap("Phone")
        tap("DSC_0420.JPG")
        sleep(2)
        shot("phone")
        tap("Edit")
        see("The photo")
        tap("+0.2") // on the dial of the exposure
        shot("edit")
        tap("Save a copy")
        see("The copy is in your photos")
        sleep(7) // the note covers the button for some seconds
        tap("Back")
        see("DSC_0420 edited.jpg")
        shot("gallery")

        tap("DSC_0420 edited.jpg")
        tap("Share")
        let sheet = NSPredicate(format: "identifier IN {'ActivityListView', 'UIActivityContentView'} OR label == 'Copy'")
        let shared = app.descendants(matching: .any).matching(sheet).firstMatch.waitForExistence(timeout: 60)
        sleep(2)
        shot("share")
        XCTAssert(shared, "No sheet for sharing:\n\(app.debugDescription)")
    }
}
