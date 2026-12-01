package dev.kimi2api.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** 登录页：内嵌 WebView 打开 kimi.com，登录后从 localStorage 读取 refresh_token。 */
class LoginActivity : Activity() {

    private lateinit var webView: WebView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#D32F2F"))
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "登录 Kimi"
            setTextColor(Color.WHITE)
            textSize = 16f
            setPadding(32, 0, 0, 0)
        }
        val save = Button(this).apply {
            text = "保存"
            setTextColor(Color.parseColor("#D32F2F"))
            setBackgroundColor(Color.YELLOW)
            layoutParams = LinearLayout.LayoutParams(180, -1).apply { leftMargin = 16; rightMargin = 16 }
        }
        bar.addView(title, LinearLayout.LayoutParams(0, -1, 1f))
        bar.addView(save)
        root.addView(bar, LinearLayout.LayoutParams(-1, 130))

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = WebViewClient()
            addJavascriptInterface(object {
                @JavascriptInterface
                fun getToken(): String = ""
            }, "__noop") // 占位，实际通过 evaluateJavascript 回调
        }
        root.addView(webView, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        save.setOnClickListener { extractToken() }
        webView.loadUrl("https://www.kimi.com")
    }

    private fun extractToken() {
        webView.evaluateJavascript(
            "(function(){try{return localStorage.getItem('refresh_token')||'';}catch(e){return '';}})()"
        ) { value ->
            val token = value?.trim('"').orEmpty()
            if (token.isEmpty()) {
                Toast.makeText(this, "未找到 refresh_token，请确认已在页面登录成功", Toast.LENGTH_LONG).show()
            } else {
                val result = Intent().apply { putExtra("token", token) }
                setResult(RESULT_OK, result)
                Toast.makeText(this, "已获取 refresh_token", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
