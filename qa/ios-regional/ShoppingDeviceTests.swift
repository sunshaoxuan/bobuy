import CoreLocation
import XCTest

final class ShoppingDeviceTests: XCTestCase {
    private let item = "Synthetic Japan Costco item"

    private func launchDevice() throws -> XCUIApplication {
        #if targetEnvironment(simulator)
        throw XCTSkip("Shopping acceptance requires the registered physical iPhone.")
        #else
        continueAfterFailure = false
        let app = XCUIApplication()
        app.launchArguments = ["--evidence-language=en-US", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        XCTAssertTrue(app.webViews["bobuy-web"].waitForExistence(timeout: 25))
        return app
        #endif
    }

    private func inject(_ latitude: Double, _ longitude: Double) {
        XCUIDevice.shared.location = XCUILocation(location: CLLocation(latitude: latitude, longitude: longitude))
    }

    private func qaAction(_ label: String, in app: XCUIApplication) {
        app.buttons["qa-controls"].tap()
        app.buttons[label].tap()
    }

    func testCartAndPrimaryAddressOnPhysicalDevice() throws {
        let app = try launchDevice()
        defer { XCUIDevice.shared.location = nil }
        let web = app.webViews["bobuy-web"]
        for label in ["Home", "Me", "Cart", "Browse"] {
            XCTAssertTrue(web.links.matching(NSPredicate(format: "label ENDSWITH %@", label))
                .firstMatch.waitForExistence(timeout: 20))
        }
        web.links["Me"].tap()
        // The operator signs in by hand. XCTest never receives or types credentials.
        XCTAssertTrue(web.links["Delivery addresses"].waitForExistence(timeout: 120),
                      "Operator sign-in or protected fixture was unavailable.")
        web.links["Delivery addresses"].tap()
        let primary = web.staticTexts.matching(identifier: "Primary")
        let secondary = web.buttons.matching(identifier: "Set as primary")
        let switchPrimary = secondary.firstMatch
        XCTAssertTrue(switchPrimary.waitForExistence(timeout: 20), "Prepare exactly two synthetic addresses.")
        XCTAssertEqual(primary.count, 1)
        XCTAssertEqual(secondary.count, 1)
        switchPrimary.tap()
        let postal = web.links.matching(NSPredicate(format: "label ENDSWITH %@", "100-0002")).firstMatch
        XCTAssertTrue(postal.waitForExistence(timeout: 20))
        qaAction("QA: Reload", in: app)
        XCTAssertTrue(switchPrimary.waitForExistence(timeout: 20))
        XCTAssertEqual(primary.count, 1)
        XCTAssertTrue(postal.waitForExistence(timeout: 20))

        inject(35.6812, 139.7671)
        web.links["Browse"].tap()
        let add = web.buttons["Add to cart: \(item)"]
        XCTAssertTrue(add.waitForExistence(timeout: 120), "Injected JP or location permission unavailable.")
        add.tap()
        XCTAssertTrue(web.staticTexts["In cart: 2"].waitForExistence(timeout: 15), "Seed cart quantity 2.")
        web.buttons["Increase quantity"].tap()
        web.buttons["Close"].firstMatch.tap()
        add.tap()
        XCTAssertTrue(web.staticTexts["In cart: 2"].waitForExistence(timeout: 15))
        web.buttons["Increase quantity"].tap()
        web.buttons["Update cart"].tap()
        qaAction("QA: Reload", in: app)
        XCTAssertTrue(add.waitForExistence(timeout: 25))
        add.tap()
        XCTAssertTrue(web.staticTexts["In cart: 3"].waitForExistence(timeout: 15))
    }

    func testInjectedRegionsClearOpenDetailOnPhysicalDevice() throws {
        let app = try launchDevice()
        defer { XCUIDevice.shared.location = nil }
        let web = app.webViews["bobuy-web"]
        let detail = web.staticTexts[item].firstMatch

        func openJapan() {
            inject(35.6812, 139.7671)
            let close = web.buttons["Close"].firstMatch
            if close.isHittable { close.tap() }
            web.links["Home"].firstMatch.tap()
            let product = web.buttons["Product details: \(item)"]
            XCTAssertTrue(product.waitForExistence(timeout: 120), "Injected JP did not produce the fixture.")
            product.tap()
            XCTAssertTrue(detail.waitForExistence(timeout: 20))
        }

        func assertCleared() {
            XCTAssertTrue(detail.waitForNonExistence(timeout: 120))
            let back = web.buttons["Go back"]
            if back.isHittable {
                back.tap()
            } else {
                web.coordinate(withNormalizedOffset: CGVector(dx: 0.01, dy: 0.45))
                    .press(forDuration: 0.05, thenDragTo: web.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.45)))
            }
            qaAction("QA: Reload", in: app)
            XCTAssertTrue(web.links["Browse"].waitForExistence(timeout: 25))
            XCTAssertFalse(detail.exists)
            qaAction("QA: Open SKU 589778", in: app)
            XCTAssertTrue(web.links["Browse"].waitForExistence(timeout: 25))
            let retry = web.buttons["Retry"].firstMatch
            XCTAssertTrue(retry.waitForExistence(timeout: 25), "Direct detail must resolve to the unavailable view.")
            XCTAssertFalse(detail.exists)
        }

        openJapan()
        inject(25.0330, 121.5654)
        assertCleared()
        openJapan()
        inject(37.7749, -122.4194)
        assertCleared()
        openJapan()
        app.buttons["region"].tap()
        app.alerts.buttons["Stop using location"].tap()
        assertCleared()
    }
}
