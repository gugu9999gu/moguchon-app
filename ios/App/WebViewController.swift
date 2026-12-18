import UIKit
import WebKit

final class WebViewController: UIViewController, WKNavigationDelegate, WKUIDelegate {
    static let startURL = URL(string: "https://moguchonforpet.co.kr/")!

    private var web: WKWebView!
    private var popups: [WKWebView] = []
    private var splash: UIView?
    private var pendingURL: URL?
    private var skipKakaoTalkOnce = false

    override var preferredStatusBarStyle: UIStatusBarStyle { .darkContent }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .white
        let config = WKWebViewConfiguration()
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        config.preferences.javaScriptCanOpenWindowsAutomatically = true // 카카오 로그인·결제 팝업
        let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? ""
        config.applicationNameForUserAgent = "Mobile/15E148 MungsuApp/\(version)"
        web = makeWebView(config)
        web.allowsBackForwardNavigationGestures = true
        let refresh = UIRefreshControl()
        refresh.addTarget(self, action: #selector(pullToRefresh(_:)), for: .valueChanged)
        web.scrollView.refreshControl = refresh

        showSplash()
        web.load(URLRequest(url: pendingURL ?? Self.startURL))
        pendingURL = nil
        DispatchQueue.main.asyncAfter(deadline: .now() + 5) { [weak self] in self?.hideSplash() } // 늦어도 5초 뒤에는 걷는다
    }

    /// 푸시 알림의 link 로 이동
    func open(_ url: URL) {
        guard isViewLoaded else { pendingURL = url; return }
        popups.forEach(closePopup)
        web.load(URLRequest(url: url))
    }

    private func makeWebView(_ config: WKWebViewConfiguration) -> WKWebView {
        let w = WKWebView(frame: .zero, configuration: config)
        w.navigationDelegate = self
        w.uiDelegate = self
        w.backgroundColor = .white
        w.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(w)
        NSLayoutConstraint.activate([
            w.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor),
            w.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            w.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            w.trailingAnchor.constraint(equalTo: view.trailingAnchor),
        ])
        return w
    }

    @objc private func pullToRefresh(_ control: UIRefreshControl) {
        web.reload()
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { control.endRefreshing() }
    }

    private func showSplash() {
        let choice = AppConfig.choose()
        let cover = UIView()
        cover.backgroundColor = choice.splash?.bg ?? .white
        let img = UIImageView(image: choice.splash?.image ?? UIImage(named: "SplashLogo"))
        img.contentMode = .scaleAspectFit
        img.translatesAutoresizingMaskIntoConstraints = false
        cover.addSubview(img)
        cover.frame = view.bounds
        cover.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(cover)
        if choice.splash != nil {
            NSLayoutConstraint.activate([
                img.topAnchor.constraint(equalTo: cover.topAnchor), img.bottomAnchor.constraint(equalTo: cover.bottomAnchor),
                img.leadingAnchor.constraint(equalTo: cover.leadingAnchor), img.trailingAnchor.constraint(equalTo: cover.trailingAnchor),
            ])
        } else {
            NSLayoutConstraint.activate([
                img.centerXAnchor.constraint(equalTo: cover.centerXAnchor), img.centerYAnchor.constraint(equalTo: cover.centerYAnchor),
                img.widthAnchor.constraint(equalToConstant: 220), img.heightAnchor.constraint(equalToConstant: 220),
            ])
        }
        splash = cover
    }

    private func hideSplash() {
        guard let v = splash else { return }
        splash = nil
        UIView.animate(withDuration: 0.25, animations: { v.alpha = 0 }, completion: { _ in v.removeFromSuperview() })
    }

    private func closePopup(_ w: WKWebView) {
        popups.removeAll { $0 === w }
        w.removeFromSuperview()
    }

    // MARK: - WKNavigationDelegate

    /// http(s) 는 앱 안에서, 그 밖의 스킴(카드사·간편결제 앱, 카카오톡, 전화, 앱스토어)은 해당 앱으로 넘긴다
    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        guard let url = action.request.url, let scheme = url.scheme?.lowercased() else { return decisionHandler(.allow) }
        if action.targetFrame?.isMainFrame == true, kakaoTalkLogin(webView, url) { return decisionHandler(.cancel) }
        if url.host == "talk-apps.kakao.com" {
            // 카카오 SDK 가 카카오톡을 여는 유니버설 링크. 카카오톡이 없으면 링크의 web 값(카카오계정 로그인)으로 간다
            UIApplication.shared.open(url, options: [.universalLinksOnly: true]) { [weak webView] opened in
                guard !opened, let web = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                    .queryItems?.first(where: { $0.name == "web" })?.value.flatMap({ URL(string: $0) }) else { return }
                webView?.load(URLRequest(url: web))
            }
            return decisionHandler(.cancel)
        }
        if ["http", "https", "about", "blob", "data", "javascript"].contains(scheme),
           url.host != "apps.apple.com", url.host != "itunes.apple.com" {
            return decisionHandler(.allow)
        }
        UIApplication.shared.open(url) // 앱이 없으면 아무 일도 일어나지 않는다
        decisionHandler(.cancel)
    }

    /// 카카오톡으로 로그인. Android MainActivity.kakaoTalkLogin 과 같다:
    /// 아임웹 카카오 버튼(카카오계정 화면으로 가는 REST 주소)을, 카카오톡이 있으면 사이트의 카카오 JS SDK 를
    /// 같은 카카오 앱의 JS 키로 다시 초기화해 열고 카카오톡 앱에서 바로 동의받는다. SDK 가 없거나 실패하면 원래 주소로 간다.
    private func kakaoTalkLogin(_ webView: WKWebView, _ url: URL) -> Bool {
        if skipKakaoTalkOnce { skipKakaoTalkOnce = false; return false }
        let key = Bundle.main.object(forInfoDictionaryKey: "KakaoJSKey") as? String ?? ""
        guard !key.isEmpty, url.host == "kauth.kakao.com", url.path == "/oauth/authorize",
              webView.url?.host?.hasSuffix("moguchonforpet.co.kr") == true,
              let talk = URL(string: "kakaotalk://"), UIApplication.shared.canOpenURL(talk),
              let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems,
              let redirect = items.first(where: { $0.name == "redirect_uri" })?.value
        else { return false }
        let state = items.first(where: { $0.name == "state" })?.value
        let pair: [Any] = [key, redirect, state.map { $0 as Any } ?? NSNull()]
        let args = (try? JSONSerialization.data(withJSONObject: pair)).flatMap { String(data: $0, encoding: .utf8) } ?? "[]"
        let js = "(function(k,r,s){try{if(!window.Kakao||!Kakao.Auth||!Kakao.init)return false;" +
            "if(Kakao.cleanup)Kakao.cleanup();Kakao.init(k);" +
            "var o={redirectUri:r,throughTalk:true};if(s)o.state=s;Kakao.Auth.authorize(o);return true}catch(e){return false}})" +
            ".apply(null,\(args))"
        webView.evaluateJavaScript(js) { [weak self, weak webView] result, _ in
            guard (result as? Bool) != true else { return }
            self?.skipKakaoTalkOnce = true
            webView?.load(URLRequest(url: url))
        }
        return true
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        if webView === web { hideSplash() }
        webView.scrollView.refreshControl?.endRefreshing()
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        let e = error as NSError
        guard webView === web, e.code != NSURLErrorCancelled, e.code != 102 /* 외부 앱으로 넘긴 경우 */ else { return }
        hideSplash()
        let retry = (e.userInfo[NSURLErrorFailingURLStringErrorKey] as? String ?? Self.startURL.absoluteString)
            .replacingOccurrences(of: "\"", with: "%22")
        webView.loadHTMLString("""
            <html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
            <body style="font-family:-apple-system,sans-serif;text-align:center;padding:30vh 24px 0;color:#333">
            <p style="font-size:17px">인터넷 연결을 확인해 주세요.</p>
            <a href="\(retry)" style="display:inline-block;margin-top:16px;padding:12px 28px;border-radius:10px;background:#1e5b3c;color:#fff;text-decoration:none">다시 시도</a>
            </body></html>
            """, baseURL: nil)
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        webView.reload() // 메모리 부족으로 웹 화면이 죽으면 다시 불러온다
    }

    // MARK: - WKUIDelegate (팝업 · alert/confirm/prompt)

    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
                 for action: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        let child = makeWebView(configuration) // 반드시 넘겨받은 configuration 을 써야 window.opener 가 이어진다
        popups.append(child)
        return child
    }

    func webViewDidClose(_ webView: WKWebView) {
        closePopup(webView)
    }

    func webView(_ webView: WKWebView, runJavaScriptAlertPanelWithMessage message: String,
                 initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping () -> Void) {
        let a = UIAlertController(title: nil, message: message, preferredStyle: .alert)
        a.addAction(UIAlertAction(title: "확인", style: .default) { _ in completionHandler() })
        present(a, animated: true)
    }

    func webView(_ webView: WKWebView, runJavaScriptConfirmPanelWithMessage message: String,
                 initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping (Bool) -> Void) {
        let a = UIAlertController(title: nil, message: message, preferredStyle: .alert)
        a.addAction(UIAlertAction(title: "취소", style: .cancel) { _ in completionHandler(false) })
        a.addAction(UIAlertAction(title: "확인", style: .default) { _ in completionHandler(true) })
        present(a, animated: true)
    }

    func webView(_ webView: WKWebView, runJavaScriptTextInputPanelWithPrompt prompt: String, defaultText: String?,
                 initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping (String?) -> Void) {
        let a = UIAlertController(title: nil, message: prompt, preferredStyle: .alert)
        a.addTextField { $0.text = defaultText }
        a.addAction(UIAlertAction(title: "취소", style: .cancel) { _ in completionHandler(nil) })
        a.addAction(UIAlertAction(title: "확인", style: .default) { _ in completionHandler(a.textFields?.first?.text) })
        present(a, animated: true)
    }
}
