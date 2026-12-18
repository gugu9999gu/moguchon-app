package kr.co.moguchonforpet.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Message
import android.util.Log
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.json.JSONObject
import java.net.URLEncoder

class MainActivity : ComponentActivity() {
    private lateinit var content: FrameLayout
    private lateinit var web: WebView
    private val popups = ArrayDeque<WebView>()
    private var splash: View? = null

    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private val pickFiles = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(r.resultCode, r.data))
        fileCallback = null
    }

    private var pendingGeo: Pair<String, GeolocationPermissions.Callback>? = null
    private val askLocation = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        pendingGeo?.let { (origin, cb) -> cb.invoke(origin, res.values.any { it }, false) }
        pendingGeo = null
    }
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        content = FrameLayout(this)
        root.addView(content, MATCH_PARENT, MATCH_PARENT)
        // targetSdk 35+ 는 화면이 상태바 밑까지 그려지므로 웹 화면만 시스템 바 높이만큼 띄운다
        ViewCompat.setOnApplyWindowInsetsListener(content) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        web = newWebView()
        content.addView(web, MATCH_PARENT, MATCH_PARENT)
        splash = splashView().also { root.addView(it, MATCH_PARENT, MATCH_PARENT) }
        setContentView(root)
        root.postDelayed({ hideSplash() }, 5000) // 페이지가 늦어도 5초 뒤에는 걷는다

        onBackPressedDispatcher.addCallback(this) {
            when {
                popups.isNotEmpty() -> closePopup(popups.last())
                web.canGoBack() -> web.goBack()
                else -> finish()
            }
        }

        web.loadUrl(linkFrom(intent) ?: BuildConfig.START_URL)
        AppConfig.refresh(this)
        Push.start(this)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        linkFrom(intent)?.let { web.loadUrl(it) }
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush() // 로그인 유지
    }

    override fun onStop() {
        super.onStop()
        AppConfig.applyIcon(this)
    }

    /** 푸시 알림의 link (FCM data). 우리 사이트 주소만 연다. */
    private fun linkFrom(intent: Intent?): String? =
        intent?.getStringExtra("link")?.takeIf { Uri.parse(it).host?.endsWith("moguchonforpet.co.kr") == true }

    private fun splashView(): View {
        val chosen = AppConfig.choose(this).splash
        val bitmap = chosen?.let { BitmapFactory.decodeFile(it.file.path) }
        return FrameLayout(this).apply {
            setBackgroundColor(if (bitmap != null) chosen.bg else Color.WHITE)
            val img = ImageView(context).apply {
                if (bitmap != null) {
                    setImageBitmap(bitmap)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                } else {
                    setImageResource(R.mipmap.ic_launcher_default_fg)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                }
            }
            val size = if (bitmap != null) MATCH_PARENT else (220 * resources.displayMetrics.density).toInt()
            addView(img, FrameLayout.LayoutParams(size, size, android.view.Gravity.CENTER))
            isClickable = true
        }
    }

    private fun hideSplash() {
        val v = splash ?: return
        splash = null
        v.animate().alpha(0f).setDuration(250).withEndAction { (v.parent as? FrameLayout)?.removeView(v) }.start()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun newWebView(): WebView = WebView(this).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            setSupportMultipleWindows(true) // 카카오 로그인·결제 팝업(window.open)
            javaScriptCanOpenWindowsAutomatically = true
            mediaPlaybackRequiresUserGesture = false
            setGeolocationEnabled(true)
            userAgentString = "$userAgentString MungsuApp/${BuildConfig.VERSION_NAME}"
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true) // 결제·소셜 로그인 iframe
        webViewClient = Client()
        webChromeClient = Chrome()
        setDownloadListener { url, _, _, _, _ -> openExternal(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }

    private fun closePopup(w: WebView) {
        popups.remove(w)
        content.removeView(w)
        w.destroy()
    }

    private fun openExternal(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }

    /** http(s) 는 앱 안에서, 그 밖의 스킴(카드사·간편결제 앱, 카카오톡, 전화 등)은 해당 앱으로 넘긴다 */
    private fun handleUrl(view: WebView, url: String): Boolean {
        val uri = Uri.parse(url)
        when (uri.scheme?.lowercase()) {
            "http", "https" -> return kakaoTalkLogin(view, uri)
            "about", "javascript", "data", "blob" -> return false
            "intent" -> {
                val intent = try {
                    Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                } catch (e: Exception) {
                    return true
                }
                // 웹페이지가 앱 내부 컴포넌트를 직접 지정해 실행하지 못하게 막는다
                intent.addCategory(Intent.CATEGORY_BROWSABLE)
                intent.component = null
                intent.selector = null
                val opened = openExternal(intent)
                Log.i("MainActivity", "intent ${intent.action ?: intent.data?.scheme} opened=$opened")
                if (opened) return true
                intent.getStringExtra("browser_fallback_url")?.let { view.loadUrl(it); return true }
                intent.`package`?.let {
                    openExternal(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${URLEncoder.encode(it, "UTF-8")}")))
                }
                return true
            }
            else -> {
                // ispmobile://, kakaotalk://, tel:, mailto: 등. 앱이 없으면 아무것도 하지 않는다
                openExternal(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
                return true
            }
        }
    }

    /**
     * 카카오톡으로 로그인.
     * 아임웹의 카카오 버튼은 카카오계정(아이디·비밀번호) 화면으로 가는 REST 주소다. 카카오톡이 깔려 있으면
     * 사이트가 불러온 카카오 JS SDK 를 같은 카카오 앱의 JS 키로 다시 초기화해 같은 로그인(같은 redirect_uri·state)을 연다.
     * (사이트의 Kakao.init 키는 카카오 로그인이 꺼진 다른 앱 것이라 그대로는 KOE004)
     * SDK 가 카카오톡을 띄우고(intent) 페이지에서 결과를 기다렸다가 /oauth?code= 로 이동하면 아임웹이 REST 키로 토큰을 받는다.
     * SDK 가 없거나 실패하면 원래 주소로 간다.
     */
    private fun kakaoTalkLogin(view: WebView, uri: Uri): Boolean {
        if (BuildConfig.KAKAO_JS_KEY.isEmpty() || uri.host != "kauth.kakao.com" || uri.path != "/oauth/authorize") return false
        if (Uri.parse(view.url ?: "").host?.endsWith("moguchonforpet.co.kr") != true) return false
        if (!isInstalled("com.kakao.talk")) return false
        val redirect = uri.getQueryParameter("redirect_uri") ?: return false
        val state = uri.getQueryParameter("state")?.let(JSONObject::quote) ?: "null"
        val js = "(function(k,r,s){try{if(!window.Kakao||!Kakao.Auth||!Kakao.init)return false;" +
            "if(Kakao.cleanup)Kakao.cleanup();Kakao.init(k);" +
            "var o={redirectUri:r,throughTalk:true};if(s)o.state=s;Kakao.Auth.authorize(o);return true}catch(e){return false}})" +
            "(${JSONObject.quote(BuildConfig.KAKAO_JS_KEY)},${JSONObject.quote(redirect)},$state)"
        view.evaluateJavascript(js) { ok -> if (ok != "true") view.loadUrl(uri.toString()) }
        return true
    }

    private fun isInstalled(pkg: String): Boolean = try {
        @Suppress("DEPRECATION") packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
            handleUrl(view, request.url.toString())

        override fun onPageFinished(view: WebView, url: String?) {
            if (view === web) hideSplash()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (!request.isForMainFrame) return
            hideSplash()
            val retry = request.url.toString().replace("\"", "%22")
            view.loadDataWithBaseURL(
                null,
                """<html><head><meta name="viewport" content="width=device-width,initial-scale=1"></head>
                <body style="font-family:sans-serif;text-align:center;padding:30vh 24px 0;color:#333">
                <p style="font-size:17px">인터넷 연결을 확인해 주세요.</p>
                <a href="$retry" style="display:inline-block;margin-top:16px;padding:12px 28px;border-radius:10px;background:#1e5b3c;color:#fff;text-decoration:none">다시 시도</a>
                </body></html>""",
                "text/html", "UTF-8", null,
            )
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            recreate() // 웹 렌더러가 죽으면 앱이 같이 죽지 않게 화면을 다시 만든다
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            val child = newWebView()
            popups.addLast(child)
            content.addView(child, MATCH_PARENT, MATCH_PARENT)
            (resultMsg.obj as WebView.WebViewTransport).webView = child
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) = closePopup(window)

        override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
            fileCallback?.onReceiveValue(null)
            fileCallback = callback
            val intent = params.createIntent().apply {
                if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
            return try {
                pickFiles.launch(intent)
                true
            } catch (e: ActivityNotFoundException) {
                fileCallback = null
                false
            }
        }

        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
            val granted = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                .any { ContextCompat.checkSelfPermission(this@MainActivity, it) == PackageManager.PERMISSION_GRANTED }
            if (granted) {
                callback.invoke(origin, true, false)
            } else {
                pendingGeo = origin to callback
                askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        }
    }
}
