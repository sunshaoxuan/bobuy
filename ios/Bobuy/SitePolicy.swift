import Foundation

enum LinkDestination: Equatable {
    case webView
    case external
    case blocked
}

enum SitePolicy {
    static let origin = URL(string: "https://bobuy.cc")!
    static let products = origin.appending(path: "products")
    static let routes = ["/", "/products", "/account", "/account/addresses", "/cart", "/login", "/register", "/forgot-password", "/reset-password"]

    static func classify(_ url: URL, userActivated: Bool) -> LinkDestination {
        guard url.scheme?.lowercased() == "https", url.user == nil, url.password == nil,
              url.port == nil || url.port == 443, let host = url.host?.lowercased()
        else { return .blocked }
        if host == "bobuy.cc" {
            let path = url.path(percentEncoded: true)
            return routes.contains(path.isEmpty ? "/" : path) ? .webView : .blocked
        }
        guard !isIdentityProvider(host), userActivated else { return .blocked }
        return .external
    }

    private static func isIdentityProvider(_ host: String) -> Bool {
        ["google.com", "googleapis.com", "firebaseapp.com", "firebaseio.com", "web.app", "appleid.apple.com", "account.apple.com"]
            .contains { host == $0 || host.hasSuffix("." + $0) }
    }

    static func shareURL(_ url: URL?) -> URL {
        guard let url, classify(url, userActivated: false) == .webView, url.path == "/products",
              let source = URLComponents(url: url, resolvingAgainstBaseURL: false)
        else { return products }
        var canonical = URLComponents(url: products, resolvingAgainstBaseURL: false)!
        let items = source.queryItems ?? []
        let publicKeys = ["product", "productSection", "merchantId", "node"]
        let publicItems = publicKeys.compactMap { key -> URLQueryItem? in
            guard let value = items.first(where: { $0.name == key })?.value, !value.isEmpty, value.count <= 128,
                  value.utf8.allSatisfy({ byte in
                      (48...57).contains(byte) || (65...90).contains(byte) || (97...122).contains(byte) || byte == 45 || byte == 95
                  })
            else { return nil }
            return .init(name: key, value: value)
        }
        canonical.queryItems = publicItems.isEmpty ? nil : publicItems
        return canonical.url ?? products
    }

    // The storefront is a React application. History updates do not reach WKNavigationDelegate.
    static var routeScript: String {
        let allowed = routes.map { "'\($0)'" }.joined(separator: ",")
        return """
        (() => {
          const allowed = new Set([\(allowed)]);
          const permitted = url => url.origin === 'https://bobuy.cc' && allowed.has(url.pathname);
          for (const method of ['pushState', 'replaceState']) {
            const original = history[method];
            history[method] = function(state, title, target) {
              if (target != null && !permitted(new URL(target, location.href))) return;
              return Reflect.apply(original, this, arguments);
            };
          }
          document.addEventListener('click', event => {
            const link = event.target instanceof Element && event.target.closest('a[href]');
            if (!link) return;
            const target = new URL(link.href, location.href);
            if (target.origin === location.origin && !permitted(target)) {
              event.preventDefault();
              event.stopImmediatePropagation();
            }
          }, true);
          const addStyle = () => {
            const style = document.createElement('style');
            style.textContent = 'a[href^="/checkout"],a[href^="/client/"],a[href^="/admin"],a[href="/support"],a[href^="/support?"],a[href^="/support/"],a[href*="/oauth"],a[href*="accounts.google.com"],a[href*="appleid.apple.com"], .checkout-cta, .support-unread-badge, .text-purchase-request, .marker-management-scope{display:none!important}';
            (document.head || document.documentElement).append(style);
          };
          document.addEventListener('DOMContentLoaded', addStyle, {once: true});
        })();
        """
    }

    // Scope commerce requests at WebKit level, including requests initiated by in-page JavaScript.
    static var networkRules: String {
        let servicePaths = ["cart", "checkout", "orders", "customer/orders", "customer/payments", "merchant/", "procurement",
                            "auth/oauth", "auth/sso", "auth/google", "auth/apple", "auth/providers", "auth/social"]
        let providerHosts = ["accounts.google.com", "appleid.apple.com", "firebaseapp.com"]
        let filters = servicePaths.map { "^https://bobuy[.]cc/api/" + $0 }
            + providerHosts.map { host in host.replacingOccurrences(of: ".", with: "[.]") }
        // Preserve the cart block for all other endpoints, including text and voice requests.
        let ordinaryCartPaths = ["$", "/lines$", "/import-draft$", "/[0-9]+/lines/[0-9]+$", "/[0-9]+/lines/[0-9]+[?]expectedVersion=[0-9]+$"]
        let rules = filters.map { ["trigger": ["url-filter": $0], "action": ["type": "block"]] }
            + ordinaryCartPaths.map {
                ["trigger": ["url-filter": "^https://bobuy[.]cc/api/cart" + $0],
                 "action": ["type": "ignore-previous-rules"]]
            }
        guard let json = try? JSONEncoder().encode(rules) else { return "" }
        return String(decoding: json, as: UTF8.self)
    }
}
