import WebKit

@MainActor
final class RegionPageBridge: NSObject, WKScriptMessageHandler {
    private static let name = "bobuyRegionPageReady"
    var pageReady: (() -> Void)?

    func install(in controller: WKUserContentController) {
        controller.add(self, name: Self.name)
        controller.addUserScript(.init(source: Self.lifecycleScript, injectionTime: .atDocumentStart, forMainFrameOnly: true))
    }

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        let origin = message.frameInfo.securityOrigin
        guard message.name == Self.name, message.frameInfo.isMainFrame,
              origin.protocol == "https", origin.host == "bobuy.cc",
              origin.port == 0 || origin.port == 443 else { return }
        pageReady?()
    }

    private static let lifecycleScript = """
    if (window === window.top && location.origin === 'https://bobuy.cc') {
      addEventListener('pageshow', () => window.webkit.messageHandlers.bobuyRegionPageReady.postMessage(null));
      addEventListener('pagehide', () => {
        window.__bobuyNativeRegionDelivery = null;
        if (typeof window.bobuySetDeviceRegion === 'function') window.bobuySetDeviceRegion(null);
      });
    }
    """

    static let deliveryScript = """
    if (window !== window.top || location.origin !== 'https://bobuy.cc') return false;
    const ticket = {};
    window.__bobuyNativeRegionDelivery = ticket;
    for (let attempt = 0; attempt < 80; attempt++) {
      if (window.__bobuyNativeRegionDelivery !== ticket) return false;
      if (typeof window.bobuySetDeviceRegion === 'function') {
        const age = message === null ? Infinity : Date.now() - Date.parse(message.observedAt);
        window.bobuySetDeviceRegion(age >= -30000 && age < 600000 ? message : null);
        return true;
      }
      await new Promise(resolve => setTimeout(resolve, 125));
    }
    return false;
    """

    static func deliver(_ region: DeviceRegion?, into view: WKWebView) {
        guard let url = view.url, SitePolicy.classify(url, userActivated: false) == .webView else { return }
        let current = region.flatMap { $0.isCurrent(at: Date()) ? $0 : nil }
        let message: Any = current.map { $0.webPayload as Any } ?? NSNull()
        view.callAsyncJavaScript(deliveryScript, arguments: ["message": message], in: nil, in: .page) { _ in }
    }
}
