package dev.kimi2api

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import dev.kimi2api.engine.KimiEngine
import dev.kimi2api.http.GatewayServer
import dev.kimi2api.http.RequestHandler
import dev.kimi2api.kimi.KimiClient
import dev.kimi2api.store.AccountStore
import dev.kimi2api.store.SettingsStore
import dev.kimi2api.ui.MainActivity
import dev.kimi2api.util.Logger

class GatewayService : Service() {

    companion object {
        const val ACTION_START = "dev.kimi2api.START"
        const val ACTION_STOP = "dev.kimi2api.STOP"
        const val ACTION_RESTART = "dev.kimi2api.RESTART"
        private const val CHANNEL_ID = "kimi_gateway"
        private const val NOTIFY_ID = 1001

        @Volatile
        var running: Boolean = false
            private set

        @Volatile
        var currentPort: Int = 0
            private set
    }

    private lateinit var settings: SettingsStore
    private lateinit var accounts: AccountStore
    private var engine: KimiEngine? = null
    private var client: KimiClient? = null
    private var server: GatewayServer? = null
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore.get(this)
        accounts = AccountStore.get(this)
        settings.ensureApiKey()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> stopGateway()
            ACTION_RESTART -> { stopGateway(); startGateway() }
            else -> startGateway()
        }
        return START_STICKY
    }

    private fun startGateway() {
        if (running) return
        try {
            val port = settings.port
            currentPort = port
            startForeground(NOTIFY_ID, buildNotification(port))

            engine = KimiEngine.get(this)
            client = KimiClient(engine!!, accounts, settings.timeoutSec)
            val srv = GatewayServer(port, RequestHandler(settings, client!!), settings.lanBind)
            srv.start()
            server = srv
            running = true
            currentPort = port
            Logger.log("服务启动，端口 $port")

            // 后台异步确保 WebView 就绪：失败不会导致服务崩溃
            Thread {
                try {
                    engine!!.ensureReady(30)
                } catch (t: Throwable) {
                    Logger.log("网页引擎后台初始化未完成: ${t.message}")
                }
            }.start()
        } catch (t: Throwable) {
            Logger.log("服务启动失败: ${t.message}")
            running = false
            stopSelf()
        }
    }

    private fun stopGateway() {
        server?.stop()
        server = null
        engine?.shutdown()
        engine = null
        client = null
        running = false
        stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() {
        server?.stop()
        running = false
        super.onDestroy()
    }

    private fun buildNotification(port: Int): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val intent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Kimi API")
            .setContentText("本地网关运行中 · $port")
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
    }
}
