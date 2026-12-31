package tw.videodl

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** 在 X 官方登入頁登入。App 不會讀取帳號密碼，只使用登入後的 cookie。 */
class LoginActivity : Activity() {
    private lateinit var web: WebView

    // X 的登入頁不會重新載入，所以定時檢查是否已登入
    private val checkLogin = object : Runnable {
        override fun run() {
            if (VideoLogic.isLoggedIn(CookieManager.getInstance().getCookie(Engine.X_URL))) {
                CookieManager.getInstance().flush()
                setResult(RESULT_OK)
                finish()
            } else {
                web.postDelayed(this, 1000)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (12 * resources.displayMetrics.density).toInt()
        val address = TextView(this).apply { setPadding(padding, padding, padding, padding); text = Engine.X_URL }
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (!request.isForMainFrame || (url.startsWith("https://") && VideoLogic.isX(url))) return false
                    Toast.makeText(this@LoginActivity, "只能開啟 X 的頁面，請用帳號和密碼登入", Toast.LENGTH_LONG).show()
                    return true
                }

                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                    address.text = url
                }
            }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(address)
            addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        })
        web.loadUrl("${Engine.X_URL}/i/flow/login")
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
        web.post(checkLogin)
    }

    override fun onPause() {
        web.removeCallbacks(checkLogin)
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}
