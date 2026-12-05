import XCTest

final class LiveCatalogEvidenceTests: XCTestCase {
    func testPublicCatalogLanguagesAndRelaunch() {
        let app = XCUIApplication()
        let systemArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        let web = app.webViews.firstMatch
        let languages = [
            ("en-US", "Language", "Product Picks", "Product details:"),
            ("zh-TW", "語言", "好物推薦", "商品詳情："),
            ("ja-JP", "言語", "おすすめ商品", "商品詳細："),
            ("zh-CN", "语言", "好物推荐", "商品详情：")
        ]
        for (code, languageLabel, navigationTitle, cardPrefix) in languages {
            app.launchArguments = systemArguments + ["--evidence-language=\(code)"]
            app.launch()
            let languageButton = web.buttons[languageLabel].firstMatch
            guard languageButton.waitForExistence(timeout: 25),
                  waitForLabel(navigationTitle, in: app.buttons["products"]) else {
                attach(app, "live-language-unavailable-\(code)")
                XCTFail("The storefront and container did not switch to \(code).")
                continue
            }

            app.terminate()
            app.launchArguments = systemArguments
            app.launch()
            guard languageButton.waitForExistence(timeout: 25),
                  waitForLabel(navigationTitle, in: app.buttons["products"]) else {
                attach(app, "live-relaunch-unavailable-\(code)")
                XCTFail("The website or native language did not persist after restart: \(code)")
                continue
            }

            let card = web.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", cardPrefix)).firstMatch
            guard card.waitForExistence(timeout: 30) else {
                attach(app, "live-catalog-unavailable-\(code)")
                XCTFail("No public product card loaded: \(code)")
                continue
            }
            if !card.isHittable { web.swipeUp() }
            attach(app, "live-product-catalog-\(code)")
            card.tap()
            let itemNumber = web.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "No.")).firstMatch
            if itemNumber.waitForExistence(timeout: 20) {
                attach(app, "live-product-detail-\(code)")
            } else {
                attach(app, "live-detail-unavailable-\(code)")
                XCTFail("The public product drawer did not expose its item number: \(code)")
            }
            app.terminate()
        }
        app.launch()
        app.buttons["account"].tap()
        let password = web.secureTextFields.firstMatch
        if password.waitForExistence(timeout: 20) {
            attach(app, "live-account-guest")
        } else {
            attach(app, "live-account-unavailable")
            XCTFail("The guest account page did not display a password field.")
        }
    }

    private func waitForLabel(_ label: String, in element: XCUIElement) -> Bool {
        let expectation = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", label), object: element)
        return XCTWaiter.wait(for: [expectation], timeout: 10) == .completed
    }

    private func attach(_ app: XCUIApplication, _ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
