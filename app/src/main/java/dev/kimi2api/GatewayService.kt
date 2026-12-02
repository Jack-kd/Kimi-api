package dev.kimi2api

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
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

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore.get(this)
        accounts = AccountStore.get(this)
        settings.ensureApiKey()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                teardown()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            ACTION_RESTART -> {
                // 只清理资源，不 stopSelf —— 否则新启动的前台服务会被立即终止。
                teardown()
                startGateway()
            }
            else -> startGateway()
        }
        return START_STICKY
    }

    /** 仅释放内部资源，不结束服务生命周期。 */
    private fun teardown() {
        server?.stop()
        server = null
        engine?.shutdown()
        engine = null
        client = null
        running = false
    }

    private fun startGateway() {
        if (running) return
        val port = settings.port

        // 1) 进入前台必须最先完成且成功。
        //    Android 14 (API 34)+ 对声明了 foregroundServiceType 的服务，
        //    必须调用带 type 的 startForeground，否则抛 MissingForegroundServiceTypeException；
        //    而 startForegroundService 启动后 5 秒内未进入前台会抛
        //    ForegroundServiceDidNotStartInTimeException 导致闪退。
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFY_ID,
                    buildNotification(port),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                @Suppress("DEPRECATION")
                startForeground(NOTIFY_ID, buildNotification(port))
            }
        } catch (t: Throwable) {
            Logger.log("前台服务启动失败: ${t.message}")
            stopSelf()
            return
        }

        currentPort = port
        running = true

        // 2) 网关与网页引擎初始化。失败只记录日志，不影响前台服务存活。
        try {
            engine = KimiEngine.get(this)
            client = KimiClient(engine!!, accounts, settings.timeoutSec)
            val srv = GatewayServer(port, RequestHandler(settings, client!!), settings.lanBind)
            srv.start()
            server = srv
            Logger.log("服务启动，端口 $port")

            Thread {
                try {
                    engine!!.ensureReady(30)
                } catch (t: Throwable) {
                    Logger.log("网页引擎后台初始化未完成: ${t.message}")
                }
            }.start()
        } catch (t: Throwable) {
            Logger.log("网关初始化失败: ${t.message}")
            teardown()
        }
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun buildNotification(port: Int): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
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
