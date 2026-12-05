import XCTest

final class LiveCatalogEvidenceTests: XCTestCase {
    func testPublicCatalogLanguagesAndRelaunch() {
        let app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        let web = app.webViews.firstMatch
        let languageButton = web.buttons.matching(NSPredicate(format: "label IN %@", ["语言", "語言", "言語", "Language"])).firstMatch
        guard languageButton.waitForExistence(timeout: 40) else {
            attach(app, "live-site-unavailable")
            XCTFail("The public storefront language control did not load.")
            return
        }

        let languages = [
            ("zh-CN", "简体中文", "语言", "好物推荐", "商品详情："),
            ("zh-TW", "繁體中文", "語言", "好物推薦", "商品詳情："),
            ("ja-JP", "日本語", "言語", "おすすめ商品", "商品詳細："),
            ("en-US", "English", "Language", "Product Picks", "Product details:")
        ]
        for (code, option, languageLabel, navigationTitle, cardPrefix) in languages {
            languageButton.tap()
            let menuOption = web.descendants(matching: .any)
                .matching(NSPredicate(format: "label == %@ OR value == %@", option, option)).firstMatch
            guard menuOption.waitForExistence(timeout: 8) else {
                attach(app, "live-language-menu-\(code)")
                XCTFail("Website language option missing: \(option)")
                return
            }
            menuOption.tap()
            guard waitForLabel(navigationTitle, in: app.buttons["products"]) else {
                attach(app, "live-language-unavailable-\(code)")
                XCTFail("The container did not follow the website language: \(code)")
                return
            }

            app.terminate()
            app.launch()
            guard languageButton.waitForExistence(timeout: 30),
                  waitForLabel(navigationTitle, in: app.buttons["products"]) else {
                attach(app, "live-relaunch-unavailable-\(code)")
                XCTFail("The website or native language did not persist after restart: \(code)")
                return
            }
            XCTAssertEqual(languageButton.label, languageLabel)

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
            app.buttons["products"].tap()
            XCTAssertTrue(languageButton.waitForExistence(timeout: 20))
        }
        app.buttons["account"].tap()
        let password = web.secureTextFields.firstMatch
        if password.waitForExistence(timeout: 20) {
            attach(app, "live-account-guest-en-US")
        } else {
            attach(app, "live-account-unavailable-en-US")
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
