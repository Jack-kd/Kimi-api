package dev.kimi2api.http

import dev.kimi2api.util.Logger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class GatewayServer(
    private val port: Int,
    private val handler: RequestHandler,
    private val lanBind: Boolean
) {
    private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)
    private val pool = Executors.newCachedThreadPool { r ->
        Thread(r, "kimi-http-${counter.incrementAndGet()}").apply { isDaemon = true }
    }
    private val reqCount = AtomicInteger(0)

    companion object {
        private val counter = AtomicInteger(0)
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val addr = if (lanBind) InetAddress.getByName("0.0.0.0") else InetAddress.getByName("127.0.0.1")
        try {
            val ss = ServerSocket()
            ss.reuseAddress = true
            ss.bind(java.net.InetSocketAddress(addr, port), 64)
            serverSocket = ss
            val actual = ss.localPort
            Logger.log("网关已启动: ${if (lanBind) "0.0.0.0" else "127.0.0.1"}:$actual")
            pool.execute {
                while (running.get()) {
                    try {
                        val socket = ss.accept()
                        pool.execute {
                            try {
                                socket.soTimeout = 180_000
                                val req = Request.parse(socket.getInputStream())
                                if (req != null) {
                                    reqCount.incrementAndGet()
                                    handler.handle(req, socket.getOutputStream())
                                }
                            } catch (t: Throwable) {
                                Logger.log("连接处理异常: ${t.message}")
                            } finally {
                                runCatching { socket.close() }
                            }
                        }
                    } catch (e: SocketException) {
                        if (running.get()) Logger.log("accept 异常: ${e.message}")
                        break
                    } catch (t: Throwable) {
                        Logger.log("accept 异常: ${t.message}")
                    }
                }
            }
        } catch (t: Throwable) {
            running.set(false)
            throw t
        }
    }

    fun requestCount(): Int = reqCount.get()

    fun isRunning(): Boolean = running.get()

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        serverSocket = null
        pool.shutdownNow()
        Logger.log("网关已停止")
    }
}
