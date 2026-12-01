package dev.kimi2api.http

import java.io.OutputStream
import java.nio.charset.StandardCharsets

class ResponseWriter(private val out: OutputStream) {

    private val buf = StringBuilder()
    private var chunked = false

    fun status(code: Int, reason: String) {
        buf.append("HTTP/1.1 $code $reason\r\n")
    }

    fun header(k: String, v: String) {
        buf.append("$k: $v\r\n")
    }

    private fun flushHeaders() {
        out.write(buf.toString().toByteArray(StandardCharsets.UTF_8))
        buf.setLength(0)
    }

    /** 普通 JSON 响应（一次性） */
    fun writeJson(code: Int, json: String) {
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        status(code, when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            500 -> "Internal Server Error"
            else -> "OK"
        })
        header("Content-Type", "application/json; charset=utf-8")
        header("Content-Length", bytes.size.toString())
        header("Access-Control-Allow-Origin", "*")
        header("Access-Control-Allow-Headers", "Authorization, Content-Type")
        header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        header("Connection", "close")
        buf.append("\r\n")
        flushHeaders()
        out.write(bytes)
        out.flush()
    }

    fun beginChunked() {
        status(200, "OK")
        header("Content-Type", "text/event-stream; charset=utf-8")
        header("Cache-Control", "no-cache")
        header("Access-Control-Allow-Origin", "*")
        header("Access-Control-Allow-Headers", "Authorization, Content-Type")
        header("Connection", "keep-alive")
        header("Transfer-Encoding", "chunked")
        buf.append("\r\n")
        flushHeaders()
        chunked = true
    }

    fun writeChunk(s: String) {
        if (!chunked) return
        val bytes = s.toByteArray(StandardCharsets.UTF_8)
        out.write(bytes.size.toString(16).toByteArray(StandardCharsets.US_ASCII))
        out.write("\r\n".toByteArray(StandardCharsets.US_ASCII))
        out.write(bytes)
        out.write("\r\n".toByteArray(StandardCharsets.US_ASCII))
        out.flush()
    }

    fun endChunked() {
        if (!chunked) return
        out.write("0\r\n\r\n".toByteArray(StandardCharsets.US_ASCII))
        out.flush()
    }
}
