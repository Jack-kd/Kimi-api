package dev.kimi2api.http

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.Charset

data class Request(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: String
) {
    fun bearerToken(): String {
        val h = headers["authorization"] ?: return ""
        return if (h.startsWith("Bearer ", ignoreCase = true)) h.substring(7).trim() else ""
    }

    companion object {
        fun parse(input: InputStream): Request? {
            val reader = BufferedReader(InputStreamReader(input, Charset.forName("UTF-8")))
            val line = reader.readLine() ?: return null
            val parts = line.split(" ")
            if (parts.size < 2) return null
            val method = parts[0].uppercase()
            val path = parts[1]
            val headers = mutableMapOf<String, String>()
            var len = 0
            while (true) {
                val l = reader.readLine() ?: break
                if (l.isEmpty()) break
                val idx = l.indexOf(':')
                if (idx > 0) {
                    val k = l.substring(0, idx).trim().lowercase()
                    val v = l.substring(idx + 1).trim()
                    headers[k] = v
                    if (k == "content-length") len = v.toIntOrNull() ?: 0
                }
            }
            val body = if (len > 0) {
                val buf = CharArray(len)
                var read = 0
                while (read < len) {
                    val n = reader.read(buf, read, len - read)
                    if (n < 0) break
                    read += n
                }
                String(buf, 0, read)
            } else ""
            return Request(method, path, headers, body)
        }
    }
}
