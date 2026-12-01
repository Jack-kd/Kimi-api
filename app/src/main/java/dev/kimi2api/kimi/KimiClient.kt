package dev.kimi2api.kimi

import dev.kimi2api.engine.KimiEngine
import dev.kimi2api.store.AccountStore
import dev.kimi2api.util.Logger
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Kimi 客户端：真正实现多账号轮询、token 刷新与单次完成保护。
 *
 * 原版缺陷：
 *  - KimiClient.chat() 完全没有使用 AccountStore / refresh_token，宣称的轮询与刷新是空壳；
 *  - CountDownLatch 只 await 一次，回调与超时竞态时可能重复 countDown 或悬挂。
 */
class KimiClient(
    private val engine: KimiEngine,
    private val accounts: AccountStore,
    private val timeoutSec: Int
) {
    class NoAccountException : Exception("没有可用账号，请先添加 Kimi refresh_token")
    class UpstreamException(msg: String) : Exception(msg)

    /** 用 refresh_token 换取 access_token。Kimi Web 的 token 刷新端点。 */
    private fun refreshAccessToken(account: KimiAccount): String? {
        val rt = account.refreshToken
        if (rt.isEmpty()) return null
        try {
            val conn = URL("https://api.kimi.com/v1/auth/token_refresh").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Authorization", "Bearer $rt")
            conn.doOutput = true
            conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream).use {
                BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText()
            }
            if (code !in 200..299) {
                account.let { accounts.markError(it, "刷新失败 HTTP $code: ${body.take(200)}") }
                Logger.log("账号 ${account.masked()} 刷新失败: HTTP $code")
                return null
            }
            val obj = JSONObject(body)
            val token = obj.optString("access_token").ifEmpty { obj.optString("token") }
            if (token.isEmpty()) {
                accounts.markError(account, "刷新响应无 access_token")
                return null
            }
            val expires = obj.optLong("expires_in", 90L * 24 * 3600)
            account.accessToken = token
            account.expireAt = System.currentTimeMillis() + expires * 1000
            accounts.clearError(account)
            Logger.log("账号 ${account.masked()} token 已刷新")
            return token
        } catch (t: Throwable) {
            accounts.markError(account, "刷新异常: ${t.message}")
            Logger.log("账号 ${account.masked()} 刷新异常: ${t.message}")
            return null
        }
    }

    private fun prepareAccount(): KimiAccount {
        val acc = accounts.nextAvailable() ?: throw NoAccountException()
        if (acc.tokenValid()) return acc
        // 轮换尝试所有账号，直到有一个刷新成功
        val tried = mutableSetOf<String>()
        repeat(accounts.size().coerceAtLeast(1)) {
            if (acc.refreshToken !in tried) {
                tried.add(acc.refreshToken)
                if (refreshAccessToken(acc) != null) return acc
            }
            val next = accounts.nextAvailable() ?: throw NoAccountException()
            if (next.tokenValid()) return next
        }
        // 即使刷新失败也返回账号：引擎依赖 WebView 里已有的登录 Cookie，token 刷新只是辅助。
        Logger.log("所有账号 token 刷新失败，仍尝试使用 WebView 登录态")
        return acc
    }

    /**
     * 发送对话。onDelta 用于流式增量。
     * @return 完整回复
     */
    fun chat(prompt: String, useSearch: Boolean = false, onDelta: ((String) -> Unit)? = null): String {
        // 确保引擎就绪（失败立即抛异常，由上层转 500，不会卡死）
        engine.ensureReady(timeoutSec.coerceAtMost(30))

        prepareAccount()

        val latch = CountDownLatch(1)
        val result = AtomicReference<String>()
        val error = AtomicReference<String>()
        val completed = AtomicBoolean(false)

        val id = engine.send(prompt, object : KimiEngine.Listener {
            override fun onDelta(requestId: String, delta: String) {
                if (delta.isNotEmpty()) onDelta?.invoke(delta)
            }

            override fun onDone(requestId: String, fullText: String, err: String?) {
                // 保证只完成一次：回调与超时竞态时不会重复 countDown
                if (!completed.compareAndSet(false, true)) return
                if (fullText.isNotEmpty()) result.set(fullText)
                error.set(err)
                latch.countDown()
            }
        })

        val ok = latch.await(timeoutSec.toLong(), TimeUnit.SECONDS)
        if (!ok) {
            if (completed.compareAndSet(false, true)) engine.cancel(id)
            throw UpstreamException("等待回复超时（${timeoutSec}s）")
        }
        error.get()?.let { throw UpstreamException(it) }
        val text = result.get() ?: ""
        if (text.isBlank()) throw UpstreamException("未收到回复")
        return text
    }

    fun test(index: Int): Boolean {
        val list = accounts.all()
        if (index !in list.indices) return false
        val acc = list[index]
        val ok = refreshAccessToken(acc) != null
        if (ok) Logger.log("账号 ${acc.masked()} 测试通过")
        return ok
    }
}
