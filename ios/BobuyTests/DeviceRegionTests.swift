import CoreLocation
import WebKit
import XCTest
@testable import Bobuy

@MainActor
final class DeviceRegionTests: XCTestCase {
    func testGeocoderResultsUseTheBundledDirectoryAndParentChain() {
        let directory = GeographicDirectory.bundled
        XCTAssertEqual(directory.match(country: "JP", administrativeArea: "東京都", locality: "府中市", accuracy: 35, reduced: false), "JP-13206")
        XCTAssertEqual(directory.match(country: "JP", administrativeArea: "広島県", locality: "府中市", accuracy: 35, reduced: false), "JP-34208")
        XCTAssertEqual(directory.match(country: "JP", administrativeArea: "東京都", locality: "府中市", accuracy: 400, reduced: false), "JP-13")
        XCTAssertEqual(directory.match(country: "JP", administrativeArea: "東京都", locality: "府中市", accuracy: 35, reduced: true), "JP")
        XCTAssertEqual(directory.match(country: "JP", administrativeArea: nil, locality: "府中市", accuracy: 35, reduced: false), "JP")
        XCTAssertEqual(directory.match(country: "TW", administrativeArea: "臺北市", locality: nil, accuracy: 1_000, reduced: true), "TW")
        XCTAssertEqual(directory.match(country: "US", administrativeArea: "CA", locality: nil, accuracy: 1_000, reduced: true), "US")
        XCTAssertNil(directory.match(country: nil, administrativeArea: "東京都", locality: "府中市", accuracy: 35, reduced: false))
        XCTAssertNil(directory.match(country: "ZZ", administrativeArea: nil, locality: nil, accuracy: 35, reduced: false))
        XCTAssertNil(directory.match(country: "JP", administrativeArea: nil, locality: nil, accuracy: 20_001, reduced: true))
    }

    func testPermissionRequestsRequireUserActionAndDenialsClear() {
        XCTAssertEqual(ForegroundRegion.authorizationAction(.notDetermined, explicitlyRequested: false), .idle)
        XCTAssertEqual(ForegroundRegion.authorizationAction(.notDetermined, explicitlyRequested: true), .request)
        XCTAssertEqual(ForegroundRegion.authorizationAction(.denied, explicitlyRequested: true), .clear)
        XCTAssertEqual(ForegroundRegion.authorizationAction(.restricted, explicitlyRequested: false), .clear)
        XCTAssertEqual(ForegroundRegion.authorizationAction(.authorizedWhenInUse, explicitlyRequested: false), .start)
    }

    func testObservationTimeAccuracyAndMovement() {
        let now = Date(timeIntervalSince1970: 1_800_000_000)
        let tokyo = CLLocationCoordinate2D(latitude: 35.68, longitude: 139.69)
        let taipei = CLLocationCoordinate2D(latitude: 25.03, longitude: 121.56)
        func fix(_ coordinate: CLLocationCoordinate2D, accuracy: Double, offset: TimeInterval) -> CLLocation {
            CLLocation(coordinate: coordinate, altitude: 0, horizontalAccuracy: accuracy, verticalAccuracy: -1,
                       timestamp: now.addingTimeInterval(offset))
        }
        let valid = fix(tokyo, accuracy: 50, offset: 0)
        XCTAssertTrue(ForegroundRegion.usable(valid, now: now))
        XCTAssertFalse(ForegroundRegion.usable(fix(tokyo, accuracy: 50, offset: -600), now: now))
        XCTAssertFalse(ForegroundRegion.usable(fix(tokyo, accuracy: 50, offset: 31), now: now))
        XCTAssertFalse(ForegroundRegion.usable(fix(tokyo, accuracy: -1, offset: 0), now: now))
        let city = DeviceRegion(areaCode: "JP-13206", observedAt: now)
        XCTAssertTrue(ForegroundRegion.requiresRecheck(fix(taipei, accuracy: 50, offset: 5), against: valid, region: city))
        XCTAssertTrue(ForegroundRegion.requiresRecheck(fix(tokyo, accuracy: 300, offset: 5), against: valid, region: city))
        XCTAssertFalse(ForegroundRegion.requiresRecheck(fix(tokyo, accuracy: 60, offset: 5), against: valid, region: city))
        XCTAssertEqual(Set(city.webPayload.keys), ["areaCode", "observedAt"])
        XCTAssertTrue(city.webPayload["observedAt"]?.hasSuffix("Z") == true)
        XCTAssertFalse(city.isCurrent(at: now.addingTimeInterval(600)))
    }

    func testFirstPartyBridgeWaitsForSetterAndClearsRegionalViews() async throws {
        let configuration = WKWebViewConfiguration()
        let bridge = RegionPageBridge()
        bridge.install(in: configuration.userContentController)
        let view = WKWebView(frame: .zero, configuration: configuration)
        let delegate = PageLoadObserver()
        view.navigationDelegate = delegate
        view.loadHTMLString(Self.shelf, baseURL: SitePolicy.products)
        await fulfillment(of: [delegate.finished], timeout: 10)

        let now = Date()
        func send(_ region: DeviceRegion?) async throws -> Bool {
            let payload: Any = region.map { $0.webPayload as Any } ?? NSNull()
            return try await view.callAsyncJavaScript(RegionPageBridge.deliveryScript,
                arguments: ["message": payload], in: nil, contentWorld: .page) as? Bool == true
        }
        func visible() async throws -> [String] {
            try await view.evaluateJavaScript("Array.from(document.querySelectorAll('main > p'), p => p.textContent)") as? [String] ?? []
        }

        let jpDelivered = try await send(DeviceRegion(areaCode: "JP", observedAt: now))
        XCTAssertTrue(jpDelivered)
        let jpVisible = try await visible()
        XCTAssertEqual(jpVisible, ["Japan catalog", "Japan search", "Japan open detail"])

        let twDelivered = try await send(DeviceRegion(areaCode: "TW", observedAt: now))
        XCTAssertTrue(twDelivered)
        let twVisible = try await visible()
        XCTAssertEqual(twVisible, ["TW catalog"])

        let usDelivered = try await send(DeviceRegion(areaCode: "US", observedAt: now))
        XCTAssertTrue(usDelivered)
        let usVisible = try await visible()
        XCTAssertEqual(usVisible, ["US catalog"])

        _ = try await send(nil)
        let absent = try await visible()
        XCTAssertEqual(absent, [])
        _ = try await send(DeviceRegion(areaCode: "JP", observedAt: now.addingTimeInterval(-600)))
        let expired = try await visible()
        XCTAssertEqual(expired, [])
        let fresh = DeviceRegion(areaCode: "JP", observedAt: Date())
        _ = try await send(fresh)
        _ = try await view.evaluateJavaScript("dispatchEvent(new PageTransitionEvent('pagehide', {persisted: true}))")
        let hidden = try await visible()
        XCTAssertEqual(hidden, [])

        let restored = XCTestExpectation(description: "Cached first-party page requests refreshed region")
        bridge.pageReady = { restored.fulfill() }
        _ = try await view.evaluateJavaScript("dispatchEvent(new PageTransitionEvent('pageshow', {persisted: true}))")
        await fulfillment(of: [restored], timeout: 5)
        _ = try await send(fresh)
        let activeAgain = try await visible()
        XCTAssertEqual(activeAgain, jpVisible)
    }

    func testOffOriginCannotReceiveRegion() async throws {
        let view = WKWebView()
        let delegate = PageLoadObserver()
        view.navigationDelegate = delegate
        // About:blank is a locally loaded document and has no first-party origin.
        view.loadHTMLString(Self.shelf, baseURL: nil)
        await fulfillment(of: [delegate.finished], timeout: 10)

        let output = try await view.callAsyncJavaScript(RegionPageBridge.deliveryScript,
            arguments: ["message": DeviceRegion(areaCode: "JP", observedAt: Date()).webPayload], in: nil, contentWorld: .page) as? Bool
        XCTAssertEqual(output, false)
    }

    private static let shelf = """
    <!doctype html><main></main><script>
    setTimeout(() => {
      const scope = document.querySelector('main');
      window.bobuySetDeviceRegion = context => {
        scope.replaceChildren();
        if (!context) return;
        ([context.areaCode === 'JP' ? 'Japan catalog' : context.areaCode + ' catalog']
          .concat(context.areaCode === 'JP' ? ['Japan search', 'Japan open detail'] : []))
          .forEach(text => { const p = document.createElement('p'); p.textContent = text; scope.append(p); });
      };
    }, 250);
    </script>
    """
}

private final class PageLoadObserver: NSObject, WKNavigationDelegate {
    let finished = XCTestExpectation(description: "Fixture page loaded")
    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) { finished.fulfill() }
}
