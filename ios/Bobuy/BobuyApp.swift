import SwiftUI
import WebKit

@main
struct BobuyApp: App {
    var body: some Scene {
        WindowGroup { BobuyScreen() }
    }
}

private struct BobuyScreen: View {
    @StateObject private var browser = Browser()
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        ShellContent(browser: browser, region: browser.region)
            .onChange(of: scenePhase, initial: true) { _, phase in
                browser.region.setForeground(phase == .active)
            }
    }
}

private struct ShellContent: View {
    @ObservedObject var browser: Browser
    @ObservedObject var region: ForegroundRegion
    @Environment(\.openURL) private var openURL
    @Environment(\.locale) private var systemLocale
    @State private var regionExplanation = false

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                tool("regionTitle", symbol: region.status == .available ? "location.fill" : "location", id: "region") {
                    regionExplanation = true
                }
                ShareLink(item: SitePolicy.shareURL(browser.location)) {
                    Image(systemName: "square.and.arrow.up")
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(Text("share"))
                .accessibilityIdentifier("share")
            }
            .buttonStyle(.borderless)
            .padding(.horizontal, 8)
            .frame(maxWidth: .infinity, alignment: .trailing)
            .background(.bar)
            Divider()
            if browser.loading {
                ProgressView()
                    .progressViewStyle(.linear)
                    .accessibilityLabel(Text("loading"))
            }
            ZStack {
                WebSurface(browser: browser)
                if let failure = browser.failure {
                    VStack(spacing: 16) {
                        Image(systemName: failure.icon).font(.largeTitle)
                            .accessibilityHidden(true)
                        Text(failure.title).font(.headline)
                            .multilineTextAlignment(.center)
                            .accessibilityIdentifier("load-error")
                        Button(action: browser.retry) {
                            Text("retry")
                                .frame(minWidth: 44, minHeight: 44)
                                .contentShape(Rectangle())
                        }
                        .buttonStyle(.borderedProminent)
                        .accessibilityIdentifier("retry")
                    }
                    .padding(24)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(Color(uiColor: .systemBackground))
                }
            }
        }
        .alert("regionTitle", isPresented: $regionExplanation) {
            Button("regionUse", action: region.enable)
            if region.status != .disabled { Button("regionStop", action: region.disable) }
            Button("cancel", role: .cancel) {}
        } message: {
            if region.status == .unavailable {
                Text("regionUnavailable")
            } else {
                Text("regionBody")
            }
        }
        .environment(\.locale, browser.siteLanguage?.locale ?? systemLocale)
        .tint(Color(red: 217.0 / 255, green: 54.0 / 255, blue: 48.0 / 255))
        .alert("externalTitle", isPresented: Binding(
            get: { browser.external != nil },
            set: { if !$0 { browser.external = nil } }
        ), presenting: browser.external) { url in
            Button("externalOpen") { openURL(url); browser.external = nil }
            Button("cancel", role: .cancel) { browser.external = nil }
        } message: { url in
            Text(url.host ?? "")
        }
    }

    private func tool(_ title: LocalizedStringKey, symbol: String, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .frame(width: 44, height: 44)
                .contentShape(Rectangle())
        }
        .accessibilityLabel(Text(title))
        .accessibilityIdentifier(id)
    }
}

private struct WebSurface: UIViewRepresentable {
    let browser: Browser

    func makeUIView(context: Context) -> WKWebView { browser.webView }
    func updateUIView(_ view: WKWebView, context: Context) {}
}

@MainActor
final class Browser: NSObject, ObservableObject, WKNavigationDelegate, WKUIDelegate {
    enum Failure: Equatable {
        case offline, unavailable, setup
        var title: LocalizedStringKey {
            switch self {
            case .offline: "offline"
            case .unavailable, .setup: "unavailable"
            }
        }
        var icon: String { self == .offline ? "wifi.slash" : "exclamationmark.circle" }
    }

    @Published private(set) var loading = true
    @Published private(set) var failure: Failure?
    @Published private(set) var location: URL?
    @Published var external: URL?
    @Published private(set) var siteLanguage: SiteLanguage?
    let webView: WKWebView
    lazy var region = ForegroundRegion { [weak self] value in
        self?.deviceRegion = value
        self?.deliverRegion()
    }
    private var deviceRegion: DeviceRegion?
    private var observations: [NSKeyValueObservation] = []
    private var target = SitePolicy.origin
    private var configured = false
    private var configuring = false
    private var activeNavigation: WKNavigation?
    #if DEBUG
    private let fixtures = ProcessInfo.processInfo.arguments.contains("--web-fixtures")
    private var fixtureOffline = ProcessInfo.processInfo.arguments.contains("--web-offline")
    #endif

    override init() {
        let configuration = WKWebViewConfiguration()
        configuration.limitsNavigationsToAppBoundDomains = true
        configuration.websiteDataStore = .default()
        configuration.preferences.javaScriptCanOpenWindowsAutomatically = false
        configuration.userContentController.addUserScript(.init(source: SitePolicy.routeScript, injectionTime: .atDocumentStart, forMainFrameOnly: true))
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("--web-fixtures") {
            configuration.websiteDataStore = .nonPersistent()
        }
        if let argument = ProcessInfo.processInfo.arguments.first(where: { $0.hasPrefix("--evidence-language=") }),
           let language = SiteLanguage(rawValue: String(argument.dropFirst("--evidence-language=".count))) {
            configuration.userContentController.addUserScript(.init(
                source: language.evidenceSelectionScript, injectionTime: .atDocumentEnd, forMainFrameOnly: true
            ))
        }
        #endif
        let regionBridge = RegionPageBridge()
        regionBridge.install(in: configuration.userContentController)
        let localeHandler = SiteLanguageHandler()
        configuration.userContentController.add(localeHandler, name: SiteLanguageHandler.name)
        configuration.userContentController.addUserScript(.init(source: SiteLanguageHandler.script, injectionTime: .atDocumentStart, forMainFrameOnly: true))
        webView = WKWebView(frame: .zero, configuration: configuration)
        super.init()
        regionBridge.pageReady = { [weak self] in self?.deliverRegion() }
        localeHandler.receive = { [weak self] language in self?.updateLanguage(language) }
        #if DEBUG
        if !fixtures { restoreLanguage() }
        #else
        restoreLanguage()
        #endif
        webView.navigationDelegate = self
        webView.uiDelegate = self
        webView.allowsBackForwardNavigationGestures = true
        webView.accessibilityIdentifier = "bobuy-web"
        observations = [
            webView.observe(\.url, options: [.new]) { [weak self] _, _ in Task { @MainActor in self?.updateNavigation() } }
        ]
        prepare()
    }

    func visit(_ url: URL) {
        guard SitePolicy.classify(url, userActivated: false) == .webView else { return }
        target = url
        guard configured else { prepare(); return }
        failure = nil
        loading = true
        #if DEBUG
        if fixtures {
            if fixtureOffline {
                fixtureOffline = false
                showFailure(.offline)
            } else {
                activeNavigation = webView.loadHTMLString(WebFixture.page, baseURL: url)
            }
            return
        }
        #endif
        activeNavigation = webView.load(URLRequest(url: url))
    }

    func retry() { visit(target) }

    private func prepare() {
        guard !configuring else { return }
        configuring = true
        loading = true
        failure = nil
        WKContentRuleListStore.default().compileContentRuleList(forIdentifier: "bobuy-pilot-v1", encodedContentRuleList: SitePolicy.networkRules) { [weak self] list, _ in
            Task { @MainActor in
                guard let self else { return }
                self.configuring = false
                guard let list else { self.showFailure(.setup); return }
                self.webView.configuration.userContentController.add(list)
                self.configured = true
                self.visit(self.target)
            }
        }
    }

    func webView(_ view: WKWebView, decidePolicyFor action: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        guard let url = action.request.url else { decisionHandler(.cancel); return }
        #if DEBUG
        if fixtures && url.absoluteString == "about:blank" {
            decisionHandler(.allow)
            return
        }
        #endif
        let userActivated = action.navigationType == .linkActivated && action.sourceFrame.isMainFrame
        let topLevel = action.targetFrame?.isMainFrame != false
        switch SitePolicy.classify(url, userActivated: userActivated && topLevel) {
        case .webView where action.targetFrame != nil && topLevel:
            if (action.request.httpMethod ?? "GET") == "GET" { target = url }
            decisionHandler(.allow)
        case .webView where userActivated && action.targetFrame == nil:
            decisionHandler(.cancel)
            visit(url)
        case .external:
            decisionHandler(.cancel)
            external = url
        default:
            decisionHandler(.cancel)
            if topLevel && loading && action.navigationType == .other { showFailure(.unavailable) }
        }
    }

    func webView(_ view: WKWebView, decidePolicyFor response: WKNavigationResponse, decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void) {
        guard response.isForMainFrame else { decisionHandler(.cancel); return }
        if let http = response.response as? HTTPURLResponse {
            guard let url = http.url, SitePolicy.classify(url, userActivated: false) == .webView else {
                decisionHandler(.cancel)
                showFailure(.unavailable)
                return
            }
            guard (200..<300).contains(http.statusCode) else {
                decisionHandler(.cancel)
                showFailure(.unavailable)
                return
            }
        }
        guard response.canShowMIMEType else {
            decisionHandler(.cancel)
            showFailure(.unavailable)
            return
        }
        decisionHandler(.allow)
    }

    func webView(_ view: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        activeNavigation = navigation
        loading = true
    }

    func webView(_ view: WKWebView, didFinish navigation: WKNavigation!) {
        guard navigation === activeNavigation else { return }
        activeNavigation = nil
        loading = false
        failure = nil
        updateNavigation()
        deliverRegion()
    }

    func webView(_ view: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        fail(navigation, error: error)
    }

    func webView(_ view: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        fail(navigation, error: error)
    }

    func webViewWebContentProcessDidTerminate(_ view: WKWebView) {
        showFailure(.unavailable)
    }

    private func fail(_ navigation: WKNavigation?, error: Error) {
        guard navigation === activeNavigation else { return }
        let error = error as NSError
        activeNavigation = nil
        if error.domain == NSURLErrorDomain && error.code == NSURLErrorCancelled {
            loading = false
            return
        }
        let offlineCodes = [NSURLErrorNotConnectedToInternet, NSURLErrorNetworkConnectionLost, NSURLErrorCannotFindHost]
        showFailure(error.domain == NSURLErrorDomain && offlineCodes.contains(error.code) ? .offline : .unavailable)
    }

    private func showFailure(_ failure: Failure) {
        activeNavigation = nil
        loading = false
        self.failure = failure
    }

    private static let languagePreference = "bobuy.lastSiteLanguage"

    private func restoreLanguage() {
        siteLanguage = UserDefaults.standard.string(forKey: Self.languagePreference).flatMap(SiteLanguage.init(rawValue:))
    }

    private func updateLanguage(_ language: SiteLanguage) {
        guard siteLanguage != language else { return }
        siteLanguage = language
        #if DEBUG
        if fixtures { return }
        #endif
        UserDefaults.standard.set(language.rawValue, forKey: Self.languagePreference)
    }

    private func deliverRegion() {
        RegionPageBridge.deliver(deviceRegion, into: webView)
    }

    private func updateNavigation() {
        let oldLocation = location
        location = webView.url
        if oldLocation != location { deliverRegion() }
        if !loading, let location, SitePolicy.classify(location, userActivated: false) == .webView { target = location }
    }
}

#if DEBUG
private enum WebFixture {
    static var page: String {
        let content = """
        <h1>Fixture catalog</h1>
        <a href="https://example.com/help">Fixture external link</a>
        <a href="https://accounts.google.com/o/oauth2/v2/auth">Fixture Google login</a>
        <button onclick="go('/cart', 'Cart')">Fixture cart</button>
        <button onclick="go('/account/addresses', 'Addresses')">Fixture addresses</button>
        <button onclick="go('/account', 'Account')">Fixture account</button>
        <div id="account" hidden><label>Password <input type="password" autocomplete="current-password"></label></div>
        <button onclick="go('/checkout', 'Checkout')">Fixture checkout</button>
        <p id="route"></p>
        <script>
          function go(path, label) {
            history.pushState({}, '', path);
            document.querySelector('#route').textContent = label + (location.pathname === path ? ' opened' : ' blocked');
            document.querySelector('#account').hidden = location.pathname !== '/account';
          }
        </script>
        """
        return """
        <!doctype html><html><head><meta name="viewport" content="width=device-width, initial-scale=1">
        <style>body{font: 17px -apple-system;margin:16px}a,button,label{display:block;margin-block:16px}</style></head>
        <body>\(content)</body></html>
        """
    }
}
#endif
