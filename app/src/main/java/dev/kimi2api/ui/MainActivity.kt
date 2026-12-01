package dev.kimi2api.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import dev.kimi2api.GatewayService
import dev.kimi2api.R
import dev.kimi2api.http.GatewayServer
import dev.kimi2api.store.AccountStore
import dev.kimi2api.store.SettingsStore
import dev.kimi2api.util.Logger

class MainActivity : Activity() {

    private lateinit var settings: SettingsStore
    private lateinit var accounts: AccountStore
    private lateinit var statusText: TextView
    private lateinit var addrText: TextView
    private lateinit var accountBox: LinearLayout
    private lateinit var logBox: TextView
    private lateinit var portEdit: EditText
    private lateinit var keyEdit: EditText
    private lateinit var modelEdit: EditText
    private lateinit var lanSwitch: CheckBox
    private lateinit var autoSwitch: CheckBox
    private lateinit var searchSwitch: CheckBox

    private val logListener: (Logger.Entry) -> Unit = { refreshLogs() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = SettingsStore.get(this)
        accounts = AccountStore.get(this)
        settings.ensureApiKey()

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 36, 36, 60)
        }
        scroll.addView(root, ViewGroup.LayoutParams(-1, -1))
        setContentView(scroll)

        root.addView(sectionTitle("Kimi API · 本地网关"))
        statusText = TextView(this).apply { textSize = 16f; setTextColor(Color.parseColor("#388E3C")) }
        root.addView(statusText)
        addrText = TextView(this).apply {
            textSize = 13f; setTextColor(Color.DKGRAY)
            setOnClickListener { copyBaseUrl() }
        }
        root.addView(addrText)

        root.addView(rowOf(
            button("启动/重启") { restartGateway() },
            button("停止") { stopGateway() }
        ))

        root.addView(sectionTitle("账号管理"))
        root.addView(rowOf(
            button("登录并添加") { startActivityForResult(Intent(this, LoginActivity::class.java), 100) },
            button("手动添加") { showAddDialog() }
        ))
        accountBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(accountBox)

        root.addView(sectionTitle("设置"))
        portEdit = editText(settings.port.toString(), "端口")
        keyEdit = editText(settings.apiKey, "API Key")
        modelEdit = editText(settings.modelName, "模型名")
        lanSwitch = checkBox("允许局域网访问 (0.0.0.0)", settings.lanBind)
        autoSwitch = checkBox("开机自启", settings.autoStart)
        searchSwitch = checkBox("默认联网搜索", settings.useSearch)
        root.addView(label("端口")); root.addView(portEdit)
        root.addView(label("API Key")); root.addView(keyEdit)
        root.addView(label("模型名")); root.addView(modelEdit)
        root.addView(lanSwitch); root.addView(autoSwitch); root.addView(searchSwitch)
        root.addView(button("保存设置") { saveSettings() })

        root.addView(sectionTitle("日志"))
        logBox = TextView(this).apply {
            textSize = 12f
            setBackgroundColor(Color.parseColor("#F5F5F5"))
            setPadding(16, 16, 16, 16)
        }
        root.addView(logBox, LinearLayout.LayoutParams(-1, 400))

        requestNotificationPermission()
        Logger.addListener(logListener)
    }

    override fun onDestroy() {
        Logger.removeListener(logListener)
        super.onDestroy()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 100 && resultCode == RESULT_OK) {
            val token = data?.getStringExtra("token") ?: return
            accounts.add(token, "登录账号")
            refreshAccounts()
            Toast.makeText(this, "账号已添加", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showAddDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 20)
        }
        val token = EditText(this).apply { hint = "refresh_token" }
        val remark = EditText(this).apply { hint = "备注（可选）" }
        box.addView(token); box.addView(remark)
        android.app.AlertDialog.Builder(this)
            .setTitle("添加账号")
            .setView(box)
            .setPositiveButton("确定") { _, _ ->
                if (token.text.isNotBlank()) {
                    accounts.add(token.text.toString(), remark.text.toString())
                    refreshAccounts()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun refreshAccounts() {
        accountBox.removeAllViews()
        val list = accounts.all()
        list.forEachIndexed { idx, a ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val info = TextView(this).apply {
                text = "${a.remark.ifEmpty { "账号 ${idx + 1}" }}\n${a.masked()}\n${if (a.disabled) "已禁用" else a.lastError.ifEmpty { "正常" }}"
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
            }
            row.addView(info)
            row.addView(button("测试") { testAccount(idx) })
            row.addView(button("删除") { accounts.remove(idx); refreshAccounts() })
            accountBox.addView(row)
        }
        if (list.isEmpty()) {
            accountBox.addView(TextView(this).apply { text = "还没有账号" })
        }
    }

    private fun testAccount(idx: Int) {
        Thread {
            val ok = try { dev.kimi2api.kimi.KimiClient(
                dev.kimi2api.engine.KimiEngine.get(this), accounts, settings.timeoutSec
            ).test(idx) } catch (t: Throwable) { false }
            runOnUiThread {
                Toast.makeText(this, if (ok) "账号可用" else "测试失败", Toast.LENGTH_SHORT).show()
                refreshAccounts()
            }
        }.start()
    }

    private fun saveSettings() {
        val port = portEdit.text.toString().toIntOrNull()
        if (port == null || port !in 1..65535) {
            Toast.makeText(this, "端口不合法", Toast.LENGTH_SHORT).show(); return
        }
        settings.port = port
        settings.apiKey = keyEdit.text.toString().trim()
        settings.modelName = modelEdit.text.toString().trim().ifEmpty { SettingsStore.DEFAULT_MODEL }
        settings.lanBind = lanSwitch.isChecked
        settings.autoStart = autoSwitch.isChecked
        settings.useSearch = searchSwitch.isChecked
        Toast.makeText(this, "已保存，重启网关生效", Toast.LENGTH_SHORT).show()
    }

    private fun restartGateway() {
        val i = Intent(this, GatewayService::class.java).apply { action = GatewayService.ACTION_RESTART }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(i) else startService(i)
    }

    private fun stopGateway() {
        val i = Intent(this, GatewayService::class.java).apply { action = GatewayService.ACTION_STOP }
        startService(i)
    }

    private fun copyBaseUrl() {
        val host = if (settings.lanBind) localIp() else "127.0.0.1"
        val url = "http://$host:${settings.port}/v1"
        val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("url", url))
        Toast.makeText(this, "已复制 $url", Toast.LENGTH_SHORT).show()
    }

    private fun localIp(): String {
        try {
            val en = java.net.NetworkInterface.getNetworkInterfaces()
            while (en.hasMoreElements()) {
                val intf = en.nextElement()
                val addrs = intf.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    if (!a.isLoopbackAddress && a is java.net.InetAddress && a.hostAddress.contains(".")) return a.hostAddress
                }
            }
        } catch (_: Exception) {}
        return "127.0.0.1"
    }

    override fun onResume() {
        super.onResume()
        refreshAccounts()
        refreshStatus()
        refreshLogs()
    }

    private fun refreshStatus() {
        val running = GatewayService.running
        statusText.text = if (running) "● 运行中" else "○ 未运行"
        val host = if (settings.lanBind) localIp() else "127.0.0.1"
        addrText.text = "Base URL: http://$host:${settings.port}/v1  (点击复制)"
        portEdit.setText(settings.port.toString())
        keyEdit.setText(settings.apiKey)
        modelEdit.setText(settings.modelName)
        lanSwitch.isChecked = settings.lanBind
        autoSwitch.isChecked = settings.autoStart
        searchSwitch.isChecked = settings.useSearch
    }

    private fun refreshLogs() {
        logBox.text = Logger.list().joinToString("\n") { "[${it.time}] ${it.text}" }
    }

    private fun sectionTitle(t: String) = TextView(this).apply {
        text = t
        textSize = 20f
        setTextColor(Color.parseColor("#D32F2F"))
        setPadding(0, 30, 0, 12)
    }

    private fun label(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        setTextColor(Color.GRAY)
        setPadding(0, 12, 0, 4)
    }

    private fun editText(value: String, hint: String) = EditText(this).apply {
        setText(value)
        this.hint = hint
    }

    private fun checkBox(text: String, checked: Boolean) = CheckBox(this).apply {
        setText(text)
        isChecked = checked
    }

    private fun button(text: String, click: () -> Unit) = Button(this).apply {
        setText(text)
        setOnClickListener { click() }
    }

    private fun rowOf(vararg views: android.view.View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { addView(it, LinearLayout.LayoutParams(0, -1, 1f)) }
    }
}
