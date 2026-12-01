package dev.kimi2api.kimi

import org.json.JSONObject

data class KimiAccount(
    val refreshToken: String,
    val remark: String = "",
    var accessToken: String = "",
    var expireAt: Long = 0L,
    var lastError: String = "",
    var disabled: Boolean = false
) {
    fun tokenValid(): Boolean = accessToken.isNotEmpty() && System.currentTimeMillis() < expireAt

    fun toJson(): JSONObject = JSONObject().apply {
        put("refresh_token", refreshToken)
        put("remark", remark)
        put("access_token", accessToken)
        put("expire_at", expireAt)
        put("last_error", lastError)
        put("disabled", disabled)
    }

    fun masked(): String = refreshToken.let {
        if (it.length <= 12) it else it.take(8) + "..." + it.takeLast(4)
    }

    companion object {
        fun fromJson(o: JSONObject): KimiAccount = KimiAccount(
            refreshToken = o.optString("refresh_token"),
            remark = o.optString("remark"),
            accessToken = o.optString("access_token"),
            expireAt = o.optLong("expire_at"),
            lastError = o.optString("last_error"),
            disabled = o.optBoolean("disabled")
        )
    }
}
