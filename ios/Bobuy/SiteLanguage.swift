import Foundation
import WebKit

enum SiteLanguage: String {
    case simplifiedChinese = "zh-CN"
    case traditionalChinese = "zh-TW"
    case japanese = "ja-JP"
    case english = "en-US"

    var locale: Locale {
        switch self {
        case .simplifiedChinese: Locale(identifier: "zh-Hans-CN")
        case .traditionalChinese: Locale(identifier: "zh-Hant-TW")
        case .japanese: Locale(identifier: "ja-JP")
        case .english: Locale(identifier: "en-US")
        }
    }
}

final class SiteLanguageHandler: NSObject, WKScriptMessageHandler {
    static let name = "bobuyLocale"
    var receive: ((SiteLanguage) -> Void)?

    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        guard message.name == Self.name, message.frameInfo.isMainFrame,
              message.frameInfo.securityOrigin.protocol == "https",
              message.frameInfo.securityOrigin.host == "bobuy.cc",
              let value = message.body as? String, let language = SiteLanguage(rawValue: value)
        else { return }
        receive?(language)
    }

    static let script = """
    (() => {
      const known = new Set(['zh-CN', 'zh-TW', 'ja-JP', 'en-US']);
      let previous;
      const publish = () => {
        const language = document.documentElement?.lang;
        if (!known.has(language) || language === previous) return;
        previous = language;
        window.webkit.messageHandlers.bobuyLocale.postMessage(language);
      };
      new MutationObserver(publish).observe(document, {
        subtree: true, childList: true, attributes: true, attributeFilter: ['lang']
      });
      publish();
    })();
    """
}
