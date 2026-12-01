package dev.kimi2api.store

import android.content.Context

/**
 * 设置持久化。与原版不同：
 *  - API Key 默认随机生成且必须填写（原版留空即放行 = 无鉴权）；
 *  - 默认只监听 127.0.0.1（原版硬编码 0.0.0.0，局域网任何人可用你的 Kimi 会话）；
 *  - allowBackup=false，SharedPreferences 不再被 adb backup 导出。
 */
class SettingsStore private constructor(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("kimi_settings_v2", Context.MODE_PRIVATE)

    companion object {
        @Volatile
        private var instance: SettingsStore? = null
        fun get(ctx: Context): SettingsStore =
            instance ?: synchronized(this) {
                instance ?: SettingsStore(ctx.applicationContext).also { instance = it }
            }

        const val DEFAULT_PORT = 9980
        const val DEFAULT_MODEL = "kimi"
        const val DEFAULT_MODEL_SEARCH = "kimi-search"
    }

    var port: Int
        get() = prefs.getInt("port", DEFAULT_PORT)
        set(v) = prefs.edit().putInt("port", v).apply()

    var apiKey: String
        get() = prefs.getString("api_key", "") ?: ""
        set(v) = prefs.edit().putString("api_key", v).apply()

    var modelName: String
        get() = prefs.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) = prefs.edit().putString("model", v).apply()

    var useSearch: Boolean
        get() = prefs.getBoolean("use_search", false)
        set(v) = prefs.edit().putBoolean("use_search", v).apply()

    var autoStart: Boolean
        get() = prefs.getBoolean("auto_start", false)
        set(v) = prefs.edit().putBoolean("auto_start", v).apply()

    /** true = 0.0.0.0；false = 仅本机 */
    var lanBind: Boolean
        get() = prefs.getBoolean("lan_bind", false)
        set(v) = prefs.edit().putBoolean("lan_bind", v).apply()

    /** 请求超时（秒） */
    var timeoutSec: Int
        get() = prefs.getInt("timeout_sec", 120)
        set(v) = prefs.edit().putInt("timeout_sec", v).apply()

    fun ensureApiKey() {
        if (apiKey.isEmpty()) {
            apiKey = "sk-kimi-" + java.util.UUID.randomUUID().toString().replace("-", "").take(24)
        }
    }
}
