package dev.kimi2api.store

import android.content.Context
import dev.kimi2api.kimi.KimiAccount
import org.json.JSONArray
import org.json.JSONObject

/**
 * 多账号存储 + 真正的轮询索引（原版的 pollIndex/tokenValid 从未被调用）。
 */
class AccountStore private constructor(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("kimi_accounts_v2", Context.MODE_PRIVATE)
    private val lock = Any()
    private val accounts = mutableListOf<KimiAccount>()
    private var poll = 0

    companion object {
        @Volatile
        private var instance: AccountStore? = null
        fun get(ctx: Context): AccountStore =
            instance ?: synchronized(this) {
                instance ?: AccountStore(ctx.applicationContext).also { it.load() }
            }
    }

    init { load() }

    private fun load() {
        synchronized(lock) {
            accounts.clear()
            runCatching {
                val arr = JSONArray(prefs.getString("accounts", "[]") ?: "[]")
                for (i in 0 until arr.length()) accounts.add(KimiAccount.fromJson(arr.getJSONObject(i)))
            }
            poll = prefs.getInt("poll", 0)
        }
    }

    private fun save() {
        val arr = JSONArray()
        synchronized(lock) { accounts.forEach { arr.put(it.toJson()) } }
        prefs.edit().putString("accounts", arr.toString()).putInt("poll", poll).apply()
    }

    fun add(refreshToken: String, remark: String): KimiAccount {
        val a = KimiAccount(refreshToken = refreshToken.trim(), remark = remark.trim())
        synchronized(lock) { accounts.add(a) }
        save()
        return a
    }

    fun remove(index: Int) {
        synchronized(lock) { if (index in accounts.indices) accounts.removeAt(index) }
        save()
    }

    fun all(): List<KimiAccount> = synchronized(lock) { ArrayList(accounts) }

    fun size(): Int = synchronized(lock) { accounts.size }

    fun update(index: Int, block: (KimiAccount) -> Unit) {
        synchronized(lock) { if (index in accounts.indices) block(accounts[index]) }
        save()
    }

    /** 轮询取下一个可用账号；全部禁用时返回 null */
    fun nextAvailable(): KimiAccount? = synchronized(lock) {
        if (accounts.isEmpty()) return@synchronized null
        val n = accounts.size
        var tried = 0
        while (tried < n) {
            val a = accounts[poll % n]
            poll = (poll + 1) % n
            if (!a.disabled) return@synchronized a
            tried++
        }
        null
    }

    fun markError(a: KimiAccount, msg: String, disable: Boolean = false) {
        synchronized(lock) {
            a.lastError = msg
            if (disable) a.disabled = true
        }
        save()
    }

    fun clearError(a: KimiAccount) {
        synchronized(lock) { a.lastError = "" }
        save()
    }
}
