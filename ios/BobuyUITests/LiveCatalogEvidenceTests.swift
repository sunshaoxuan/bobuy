import XCTest

final class LiveCatalogEvidenceTests: XCTestCase {
    func testRecordPublicProductCatalogAndDetail() {
        let app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        let web = app.webViews.firstMatch
        let card = web.buttons.matching(NSPredicate(
            format: "label BEGINSWITH %@ OR label BEGINSWITH %@ OR label BEGINSWITH %@ OR label BEGINSWITH %@",
            "Product details:", "商品详情：", "商品詳情：", "商品詳細："
        )).firstMatch
        guard card.waitForExistence(timeout: 45) else {
            attach(app, "live-catalog-unavailable")
            XCTFail("No public product card loaded. See the screenshot for the observed state.")
            return
        }
        if !card.isHittable { web.swipeUp() }
        attach(app, "live-product-catalog")
        card.tap()
        let code = web.staticTexts.matching(NSPredicate(format: "label BEGINSWITH %@", "No.")).firstMatch
        guard code.waitForExistence(timeout: 20) else {
            attach(app, "live-detail-unavailable")
            XCTFail("The public product drawer did not expose its item number.")
            return
        }
        attach(app, "live-product-detail")
    }

    private func attach(_ app: XCUIApplication, _ name: String) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
