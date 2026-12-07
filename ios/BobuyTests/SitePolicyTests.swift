import XCTest
@testable import Bobuy

final class SitePolicyTests: XCTestCase {
    func testMainFrameAllowlist() throws {
        for route in SitePolicy.routes {
            let url = try XCTUnwrap(URL(string: "https://bobuy.cc" + route + "?product=p_1"))
            XCTAssertEqual(SitePolicy.classify(url, userActivated: false), .webView)
        }

        let blocked = [
            "http://bobuy.cc/products", "https://bobuy.cc:8443/products", "https://user@bobuy.cc/products",
            "https://bobuy.cc/cart", "https://bobuy.cc/admin", "https://bobuy.cc/%61ccount",
            "https://bobuy.cc/api/auth/google", "https://accounts.google.com/o/oauth2/v2/auth",
            "https://appleid.apple.com/auth/authorize", "https://pilot.firebaseapp.com/__/auth/handler",
            "javascript:alert(1)", "data:text/html,test", "file:///tmp/example", "custom://login"
        ]
        for address in blocked {
            let url = try XCTUnwrap(URL(string: address))
            XCTAssertEqual(SitePolicy.classify(url, userActivated: true), .blocked, address)
        }
    }

    func testOutsideOriginRequiresActivatedLink() throws {
        for address in ["https://example.com/help", "https://bobuy.cc.example.com/products", "https://www.bobuy.cc/products"] {
            let url = try XCTUnwrap(URL(string: address))
            XCTAssertEqual(SitePolicy.classify(url, userActivated: false), .blocked, address)
            XCTAssertEqual(SitePolicy.classify(url, userActivated: true), .external, address)
        }
    }

    func testSupportEntryStaysBlockedAndHidden() throws {
        let support = try XCTUnwrap(URL(string: "https://bobuy.cc/support"))
        XCTAssertEqual(SitePolicy.classify(support, userActivated: true), .blocked)
        XCTAssertFalse(SitePolicy.routes.contains("/support"))
        XCTAssertTrue(SitePolicy.routeScript.contains("a[href=\"/support\"]"))
        XCTAssertTrue(SitePolicy.routeScript.contains(".support-unread-badge"))
    }

    func testShareOnlyIncludesPublicProductMetadata() throws {
        let detail = try XCTUnwrap(URL(string: "https://bobuy.cc/products?product=abc_1&token=secret&email=a@example.test&node=42#private"))
        XCTAssertEqual(SitePolicy.shareURL(detail).absoluteString, "https://bobuy.cc/products?product=abc_1&node=42")
        let reset = try XCTUnwrap(URL(string: "https://bobuy.cc/reset-password?token=secret"))
        XCTAssertEqual(SitePolicy.shareURL(reset), SitePolicy.products)
    }
}
