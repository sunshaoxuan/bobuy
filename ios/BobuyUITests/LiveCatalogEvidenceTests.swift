import XCTest

final class LiveCatalogEvidenceTests: XCTestCase {
    func testPublicCatalogLanguagesAndRelaunch() {
        let app = XCUIApplication()
        let systemArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        let web = app.webViews.firstMatch
        let languages = [
            ("en-US", "Browse", "Show nearby availability", "Product details:"),
            ("zh-TW", "瀏覽", "顯示目前地區可購商品", "商品詳情："),
            ("ja-JP", "商品一覧", "現在地で購入可能な商品を表示", "商品詳細："),
            ("zh-CN", "浏览", "显示当前地区可购商品", "商品详情：")
        ]
        for (code, browseLabel, regionLabel, cardPrefix) in languages {
            app.launchArguments = systemArguments + ["--evidence-language=\(code)"]
            app.launch()
            let browseTab = web.links[browseLabel].firstMatch
            guard browseTab.waitForExistence(timeout: 25),
                  waitForLabel(regionLabel, in: app.buttons["region"]) else {
                attach(app, "live-language-unavailable-\(code)")
                XCTFail("The storefront and container did not switch to \(code).")
                continue
            }

            app.terminate()
            app.launchArguments = systemArguments
            app.launch()
            guard browseTab.waitForExistence(timeout: 25),
                  waitForLabel(regionLabel, in: app.buttons["region"]) else {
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
        app.launchArguments = systemArguments + ["--evidence-language=en-US"]
        app.launch()
        // The phone shell labels the account tab "Me". The desktop header uses aria-label "My account".
        let mobileAccount = web.links["Me"].firstMatch
        let headerAccount = web.links["My account"].firstMatch
        XCTAssertTrue(mobileAccount.waitForExistence(timeout: 20) || headerAccount.waitForExistence(timeout: 5))
        (mobileAccount.exists ? mobileAccount : headerAccount).tap()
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
