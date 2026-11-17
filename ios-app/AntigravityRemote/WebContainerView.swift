import Network
import SwiftUI
import UIKit
import WebKit

struct WebContainerView: UIViewRepresentable {
    let baseURL: URL
    let initialLoadURL: URL
    let socksPort: Int
    @Binding var pendingDeepLinkPath: String?
    var onError: (String?) -> Void

    private static let storeIdentifier = UUID(uuidString: "A6719A71-0001-4000-8000-100800018765")!

    static func clearSessionCookies() {
        let dataStore = WKWebsiteDataStore(forIdentifier: storeIdentifier)
        dataStore.httpCookieStore.getAllCookies { cookies in
            for cookie in cookies {
                dataStore.httpCookieStore.delete(cookie)
            }
        }
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(baseURL: baseURL, onError: onError, onSSOLanded: { webView in
            if let path = pendingDeepLinkPath {
                let clean = path.hasPrefix("/") ? path : "/" + path
                if let dest = URL(string: baseURL.absoluteString.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + clean) {
                    webView.load(URLRequest(url: dest))
                }
                DispatchQueue.main.async {
                    pendingDeepLinkPath = nil
                }
            }
        })
    }

    func makeUIView(context: Context) -> WKWebView {
        // CRITICAL (iOS 17+): Bind SOCKS5 proxyConfigurations on WKWebsiteDataStore
        // BEFORE instantiating WKWebViewConfiguration and WKWebView so WebKit does
        // not cache direct-bypass connection pools for wss:// and HTTP/2 streams.
        let dataStore = WKWebsiteDataStore(forIdentifier: Self.storeIdentifier)
        if let port = NWEndpoint.Port(rawValue: UInt16(socksPort)) {
            let endpoint = NWEndpoint.hostPort(host: .ipv4(.loopback), port: port)
            dataStore.proxyConfigurations = [ProxyConfiguration(socksv5Proxy: endpoint)]
        }

        let config = WKWebViewConfiguration()
        config.websiteDataStore = dataStore
        config.allowsInlineMediaPlayback = true
        config.defaultWebpagePreferences.allowsContentJavaScript = true

        let webView = WKWebView(frame: .zero, configuration: config)
        let darkBg = UIColor(red: 0x11 / 255.0, green: 0x11 / 255.0, blue: 0x11 / 255.0, alpha: 1.0)
        webView.isOpaque = false
        webView.backgroundColor = darkBg
        webView.scrollView.backgroundColor = darkBg
        webView.scrollView.contentInsetAdjustmentBehavior = .never
        webView.allowsBackForwardNavigationGestures = true
        webView.navigationDelegate = context.coordinator
        webView.uiDelegate = context.coordinator

        context.coordinator.webView = webView
        webView.load(URLRequest(url: initialLoadURL))
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {
        context.coordinator.baseURL = baseURL
        if let path = pendingDeepLinkPath,
           let cur = webView.url,
           !cur.path.contains("/__agy/sso") {
            let clean = path.hasPrefix("/") ? path : "/" + path
            if let dest = URL(string: baseURL.absoluteString.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + clean) {
                webView.load(URLRequest(url: dest))
            }
            DispatchQueue.main.async {
                pendingDeepLinkPath = nil
            }
        }
    }

    final class Coordinator: NSObject, WKNavigationDelegate, WKUIDelegate {
        var baseURL: URL
        var onError: (String?) -> Void
        var onSSOLanded: (WKWebView) -> Void
        weak var webView: WKWebView?

        init(baseURL: URL, onError: @escaping (String?) -> Void, onSSOLanded: @escaping (WKWebView) -> Void) {
            self.baseURL = baseURL
            self.onError = onError
            self.onSSOLanded = onSSOLanded
        }

        func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
            guard let url = navigationAction.request.url else {
                decisionHandler(.allow)
                return
            }
            if url.scheme == "http" || url.scheme == "https" {
                if url.host != baseURL.host {
                    UIApplication.shared.open(url)
                    decisionHandler(.cancel)
                    return
                }
            }
            decisionHandler(.allow)
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            onError(nil)
            if let cur = webView.url, !cur.path.contains("/__agy/sso") {
                onSSOLanded(webView)
            }
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            reportIfFatal(error)
        }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            reportIfFatal(error)
        }

        func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
            webView.reload()
        }

        func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
            if let url = navigationAction.request.url {
                if url.host == baseURL.host {
                    webView.load(URLRequest(url: url))
                } else {
                    UIApplication.shared.open(url)
                }
            }
            return nil
        }

        func webView(_ webView: WKWebView, runJavaScriptAlertPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping () -> Void) {
            let alert = UIAlertController(title: nil, message: message, preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: "OK", style: .default) { _ in completionHandler() })
            if presentAlert(alert) == nil {
                completionHandler()
            }
        }

        func webView(_ webView: WKWebView, runJavaScriptConfirmPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping (Bool) -> Void) {
            let alert = UIAlertController(title: nil, message: message, preferredStyle: .alert)
            alert.addAction(UIAlertAction(title: "Cancel", style: .cancel) { _ in completionHandler(false) })
            alert.addAction(UIAlertAction(title: "Confirm", style: .destructive) { _ in completionHandler(true) })
            if presentAlert(alert) == nil {
                completionHandler(false)
            }
        }

        func webView(_ webView: WKWebView, runJavaScriptTextInputPanelWithPrompt prompt: String, defaultText: String?, initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping (String?) -> Void) {
            let alert = UIAlertController(title: nil, message: prompt, preferredStyle: .alert)
            alert.addTextField { $0.text = defaultText }
            alert.addAction(UIAlertAction(title: "Cancel", style: .cancel) { _ in completionHandler(nil) })
            alert.addAction(UIAlertAction(title: "OK", style: .default) { _ in
                completionHandler(alert.textFields?.first?.text)
            })
            if presentAlert(alert) == nil {
                completionHandler(nil)
            }
        }

        private func reportIfFatal(_ error: Error) {
            let nsErr = error as NSError
            if nsErr.domain == NSURLErrorDomain && nsErr.code == NSURLErrorCancelled {
                return
            }
            onError(error.localizedDescription)
        }

        @discardableResult
        private func presentAlert(_ alert: UIAlertController) -> Void? {
            guard let scene = UIApplication.shared.connectedScenes.first(where: { $0.activationState == .foregroundActive }) as? UIWindowScene,
                  var top = scene.windows.first(where: { $0.isKeyWindow })?.rootViewController else {
                return nil
            }
            while let presented = top.presentedViewController {
                top = presented
            }
            top.present(alert, animated: true)
            return ()
        }
    }
}
