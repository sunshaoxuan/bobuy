import XCTest

final class WebContainerTests: XCTestCase {
    func testOfflineRetryAndScopedNavigation() {
        let app = XCUIApplication()
        app.launchArguments = ["--web-fixtures", "--web-offline", "-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()

        XCTAssertTrue(app.staticTexts["load-error"].waitForExistence(timeout: 15))
        app.buttons["retry"].tap()
        XCTAssertTrue(app.webViews.staticTexts["Fixture catalog"].waitForExistence(timeout: 15))

        app.webViews.buttons["Fixture cart"].tap()
        XCTAssertTrue(app.webViews.staticTexts["Cart opened"].waitForExistence(timeout: 5))
        app.webViews.buttons["Fixture addresses"].tap()
        XCTAssertTrue(app.webViews.staticTexts["Addresses opened"].waitForExistence(timeout: 5))
        app.webViews.buttons["Fixture checkout"].tap()
        XCTAssertTrue(app.webViews.staticTexts["Checkout blocked"].waitForExistence(timeout: 5))
        XCTAssertFalse(app.webViews.links["Fixture Google login"].isHittable)

        app.webViews.links["Fixture external link"].tap()
        XCTAssertTrue(app.buttons["Open in browser"].waitForExistence(timeout: 5))
        let cancel = app.alerts.buttons["Cancel"]
        XCTAssertTrue(cancel.waitForExistence(timeout: 5))
        cancel.tap()

        app.webViews.buttons["Fixture account"].tap()
        XCTAssertTrue(app.webViews.staticTexts["Account opened"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.webViews.secureTextFields.firstMatch.exists)
        XCTAssertTrue(app.buttons["share"].isEnabled)
    }

    func testNarrowShellInFourLanguages() {
        for (language, region) in [("en", "en_US"), ("zh-Hans", "zh_CN"), ("zh-Hant", "zh_TW"), ("ja", "ja_JP")] {
            let app = XCUIApplication()
            app.launchArguments = ["--web-fixtures", "--web-offline", "-AppleLanguages", "(\(language))", "-AppleLocale", region]
            app.launch()
            let error = app.staticTexts["load-error"]
            XCTAssertTrue(error.waitForExistence(timeout: 15))
            let viewport = app.frame
            XCTAssertEqual(viewport.width, 375, accuracy: 1)
            let controls = ["region", "share", "retry"].map { app.buttons[$0] }
            for control in controls {
                XCTAssertTrue(control.exists, "\(language) \(control.identifier)")
                XCTAssertGreaterThanOrEqual(control.frame.height, 44, "\(language) \(control.identifier)")
                XCTAssertGreaterThanOrEqual(control.frame.width, 44)
                XCTAssertTrue(viewport.contains(control.frame))
            }
            XCTAssertTrue(viewport.contains(error.frame))
            let geometry = controls.map { "\($0.identifier) \($0.frame)" }.joined(separator: "\n")
            let measurements = XCTAttachment(string: "Viewport \(viewport)\nMessage \(error.frame)\n\(geometry)")
            measurements.name = "\(language)-geometry"
            measurements.lifetime = .keepAlways
            add(measurements)
            attach(app, name: "\(language)-offline")
            app.buttons["retry"].tap()
            XCTAssertTrue(app.webViews.staticTexts["Fixture catalog"].waitForExistence(timeout: 15))
            attach(app, name: "\(language)-catalog")
            app.buttons["region"].tap()
            let titles = ["en": "Show nearby availability", "zh-Hans": "显示当前地区可购商品",
                          "zh-Hant": "顯示目前地區可購商品", "ja": "現在地で購入可能な商品を表示"]
            guard let title = titles[language] else { return XCTFail("Missing expected locale") }
            XCTAssertTrue(app.alerts.staticTexts[title].waitForExistence(timeout: 5))
            attach(app, name: "\(language)-region-permission")
            app.terminate()
        }
    }

    private func attach(_ app: XCUIApplication, name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
