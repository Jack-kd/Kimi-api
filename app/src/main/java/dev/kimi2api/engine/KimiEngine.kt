package dev.kimi2api.engine

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.kimi2api.util.Logger
import org.json.JSONObject
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Kimi 网页自动化引擎（KimiApi 的核心）。
 *
 * 与原版的区别（原版崩溃点）：
 *  1. 原版用 WindowManager.addView(1x1, TYPE_APPLICATION_OVERLAY) 在后台服务里挂隐藏 WebView，
 *     在 Android 10+ 无 SYSTEM_ALERT_WINDOW / 后台启动限制下极易失败；且失败被 catch 吞掉，
 *     webView 为 null 或永不 ready，首条请求 evaluateJavascript 直接 NPE 或 180s 阻塞。
 *     本版用 Application Context + detached WebView，不依赖 overlay 权限。
 *  2. 原版任何线程都能操作 WebView；本版严格主线程创建与调用。
 *  3. 原版 ready 无超时、无失败回调；本版显式状态机 + CountDownLatch + 超时即回调错误。
 */
class KimiEngine private constructor(private val appContext: Context) {

    private val handler = Handler(Looper.getMainLooper())
    private val seq = AtomicLong(0)
    private val pending = Collections.synchronizedMap(mutableMapOf<String, PendingReq>())

    @Volatile
    private var webView: WebView? = null

    @Volatile
    private var state = State.IDLE

    private enum class State { IDLE, INITIALIZING, READY, ERROR }

    data class PendingReq(
        val id: String,
        val listener: Listener,
        var lastText: String = "",
        var done: Boolean = false
    )

    interface Listener {
        fun onDelta(id: String, delta: String)
        fun onDone(id: String, fullText: String, err: String?)
    }

    companion object {
        private const val PAGE_URL = "https://www.kimi.com/chat/new"
        @Volatile
        private var instance: KimiEngine? = null

        fun get(ctx: Context): KimiEngine =
            instance ?: synchronized(this) {
                instance ?: KimiEngine(ctx.applicationContext).also { instance = it }
            }
    }

    private val pollFn = """
        (function(){
          if (window.__KM_POLL__) return;
          window.__KM_POLL__ = function(rid){
            var tries=0, stable=0, last='';
            var timer=setInterval(function(){
              tries++;
              var items=document.querySelectorAll('.chat-content-item-assistant');
              var baseline=window.__KM_BASELINE__||0;
              if(items.length<=baseline){
                if(tries>150){clearInterval(timer);Native.onPoll(rid,last,true);}
                return;
              }
              var el=items[items.length-1];
              var box=el.querySelector('.segment-content-box')||el;
              var txt=(box.innerText||'').trim();
              var hasAction=!!el.querySelector('.segment-user-action-row');
              if(txt===last){stable++;}else{stable=0;last=txt;Native.onPoll(rid,txt,false);}
              var thinking=(el.innerText||'').indexOf('思考中')>=0||(el.innerText||'').indexOf('正在思考')>=0;
              if((hasAction||(stable>=3&&!thinking&&txt.length>0))&&txt.length>0){
                clearInterval(timer);Native.onPoll(rid,txt,true);return;
              }
              if(tries>300){clearInterval(timer);Native.onPoll(rid,last,true);}
            },600);
          };
        })()
    """.trimIndent()

    private inner class NativeBridge {
        @JavascriptInterface
        fun onPoll(rid: String, text: String, done: Boolean) {
            val req = pending[rid] ?: return
            if (req.done) return
            if (text.length > req.lastText.length && text.startsWith(req.lastText)) {
                val delta = text.substring(req.lastText.length)
                req.lastText = text
                handler.post { runCatching { req.listener.onDelta(rid, delta) } }
            } else if (text != req.lastText) {
                req.lastText = text
            }
            if (done) {
                req.done = true
                pending.remove(rid)
                val full = req.lastText
                handler.post { runCatching { req.listener.onDone(rid, full, null) } }
            }
        }
    }

    val isReady: Boolean get() = state == State.READY

    /** 确保 WebView 就绪。失败时抛异常，由调用方转成 500，绝不静默卡死。 */
    fun ensureReady(timeoutSec: Int = 30) {
        if (state == State.READY && webView != null) return
        val latch = CountDownLatch(1)
        initWebView(onReady = { latch.countDown() }, onError = { latch.countDown() })
        if (!latch.await(timeoutSec.toLong(), TimeUnit.SECONDS)) {
            state = State.ERROR
            throw IllegalStateException("Kimi 网页引擎初始化超时（${timeoutSec}s）")
        }
        if (state != State.READY || webView == null) {
            throw IllegalStateException("Kimi 网页引擎未就绪，请确认已登录 kimi.com")
        }
    }

    private fun initWebView(onReady: () -> Unit, onError: () -> Unit) {
        if (state == State.INITIALIZING || state == State.READY) return
        state = State.INITIALIZING
        postOnMain {
            try {
                @SuppressLint("SetJavaScriptEnabled")
                val wv = WebView(appContext)
                wv.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    cacheMode = WebSettings.LOAD_DEFAULT
                    // 不设置 userAgentOverride，保持默认即可
                }
                CookieManager.getInstance().apply {
                    setAcceptCookie(true)
                    setAcceptThirdPartyCookies(wv, true)
                }
                wv.addJavascriptInterface(NativeBridge(), "Native")
                wv.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        if (url != null && url.contains("kimi.com")) {
                            state = State.READY
                            Logger.log("Kimi 网页引擎就绪")
                            onReady()
                        }
                    }

                    override fun onReceivedError(
                        view: WebView?, request: android.webkit.WebResourceRequest?,
                        error: android.webkit.WebResourceError?
                    ) {
                        Logger.log("网页加载错误: ${error?.errorCode}")
                    }
                }
                webView = wv
                wv.loadUrl(PAGE_URL)
            } catch (t: Throwable) {
                state = State.ERROR
                Logger.log("Kimi 网页引擎初始化失败: ${t.message}")
                onError()
            }
        }
    }

    /** 发送 prompt；返回请求 id。所有失败都通过 listener.onDone 回报。 */
    fun send(prompt: String, listener: Listener): String {
        val id = "r" + seq.incrementAndGet()
        pending[id] = PendingReq(id, listener)

        postOnMain {
            val wv = webView
            if (state != State.READY || wv == null) {
                pending.remove(id)
                listener.onDone(id, "", "Kimi 引擎未就绪")
                return@postOnMain
            }
            try {
                // 注入轮询函数
                wv.evaluateJavascript(pollFn, null)
                // 拼装发送脚本；JSONObject.quote 保证 prompt 里的引号/换行安全转义
                val js = "(function(){" +
                    "var b=document.querySelector('[contenteditable=\"true\"]');" +
                    "if(!b){Native.onPoll('$id','',true);return;}" +
                    "window.__KM_BASELINE__=document.querySelectorAll('.chat-content-item-assistant').length;" +
                    "b.focus();document.execCommand('selectAll',false,null);" +
                    "document.execCommand('delete',false,null);" +
                    "document.execCommand('insertText',false,${JSONObject.quote(prompt)});" +
                    "setTimeout(function(){b.dispatchEvent(new KeyboardEvent('keydown'," +
                    "{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));},400);" +
                    "window.__KM_POLL__('$id');" +
                    "})()"
                wv.evaluateJavascript(js, null)
            } catch (t: Throwable) {
                pending.remove(id)
                listener.onDone(id, "", "JS 注入失败: ${t.message}")
            }
        }
        return id
    }

    /** 超时兜底：由 KimiClient 调用，清理卡住的请求 */
    fun cancel(id: String) {
        val req = pending.remove(id) ?: return
        req.done = true
        handler.post { runCatching { req.listener.onDone(id, req.lastText, "等待回复超时") } }
    }

    fun shutdown() {
        postOnMain {
            webView?.let { runCatching { it.destroy() } }
            webView = null
            state = State.IDLE
        }
    }

    private fun postOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else handler.post(block)
    }
}
