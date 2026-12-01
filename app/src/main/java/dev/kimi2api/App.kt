package dev.kimi2api

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // 初始化设置（生成默认 API Key）
        dev.kimi2api.store.SettingsStore.get(this).ensureApiKey()
    }
}
