package dev.kimi2api.http

import dev.kimi2api.kimi.KimiClient
import dev.kimi2api.store.SettingsStore
import dev.kimi2api.util.Logger
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStream
import java.util.UUID

class RequestHandler(private val settings: SettingsStore, private val kimi: KimiClient) {

    fun handle(req: Request, out: OutputStream) {
        val writer = ResponseWriter(out)
        try {
            val path = req.path.substringBefore("?")
            when {
                req.method == "OPTIONS" -> writer.writeJson(200, "{}")
                path == "/health" -> writer.writeJson(200, "{\"status\":\"ok\"}")
                path == "/v1/models" && req.method == "GET" -> {
                    if (auth(req, writer)) writer.writeJson(200, modelsJson())
                }
                path == "/v1/chat/completions" && req.method == "POST" -> {
                    if (auth(req, writer)) handleChat(req, writer)
                }
                else -> writer.writeJson(404, errorJson("Not found: $path", "invalid_request_error"))
            }
        } catch (t: Throwable) {
            Logger.log("请求处理异常: ${t.message}")
            runCatching { writer.writeJson(500, errorJson(t.message ?: "internal error", "api_error")) }
        }
    }

    private fun auth(req: Request, writer: ResponseWriter): Boolean {
        val key = settings.apiKey
        // 改进：API Key 不允许为空（原版留空 = 任意人可用）
        if (key.isEmpty() || req.bearerToken() != key) {
            writer.writeJson(401, errorJson("Invalid API key", "invalid_api_key"))
            return false
        }
        return true
    }

    private fun errorJson(msg: String, type: String): String = JSONObject().apply {
        put("error", JSONObject().apply {
            put("message", msg)
            put("type", type)
        })
    }.toString()

    private fun modelsJson(): String {
        val name = settings.modelName
        val search = SettingsStore.DEFAULT_MODEL_SEARCH
        val arr = JSONArray()
            .put(JSONObject().apply {
                put("id", name); put("object", "model"); put("owned_by", "kimi-web"); put("created", System.currentTimeMillis() / 1000)
            })
            .put(JSONObject().apply {
                put("id", search); put("object", "model"); put("owned_by", "kimi-web"); put("created", System.currentTimeMillis() / 1000)
            })
        return JSONObject().apply {
            put("object", "list")
            put("data", arr)
        }.toString()
    }

    private fun buildPrompt(body: JSONObject): String {
        val msgs = body.optJSONArray("messages") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until msgs.length()) {
            val m = msgs.optJSONObject(i) ?: continue
            val role = m.optString("role", "user")
            val content = m.optString("content")
            if (content.isEmpty()) continue
            when (role) {
                "system" -> sb.append("[system] ").append(content).append("\n")
                "assistant" -> sb.append("[assistant] ").append(content).append("\n")
                else -> sb.append(content).append("\n")
            }
        }
        return sb.toString().trim()
    }

    private fun completionJson(id: String, created: Long, model: String, content: String, finish: String = "stop"): String =
        JSONObject().apply {
            put("id", id)
            put("object", "chat.completion")
            put("created", created)
            put("model", model)
            put("choices", JSONArray().put(JSONObject().apply {
                put("index", 0)
                put("message", JSONObject().apply { put("role", "assistant"); put("content", content) })
                put("finish_reason", finish)
            }))
            put("usage", JSONObject().apply {
                put("prompt_tokens", 0)
                put("completion_tokens", 0)
                put("total_tokens", 0)
            })
        }.toString()

    private fun sseChunk(id: String, created: Long, model: String, delta: JSONObject, finish: String? = null): String {
        val chunk = JSONObject().apply {
            put("id", id)
            put("object", "chat.completion.chunk")
            put("created", created)
            put("model", model)
            put("choices", JSONArray().put(JSONObject().apply {
                put("index", 0)
                put("delta", delta)
                if (finish != null) put("finish_reason", finish)
            }))
        }
        return "data: $chunk\n\n"
    }

    private fun sseError(msg: String): String =
        "data: ${JSONObject().apply { put("error", msg) }}\n\ndata: [DONE]\n\n"

    private fun handleChat(req: Request, writer: ResponseWriter) {
        val body = runCatching { JSONObject(req.body) }.getOrElse {
            writer.writeJson(400, errorJson("Invalid JSON body", "invalid_request_error"))
            return
        }
        val prompt = buildPrompt(body)
        if (prompt.isEmpty()) {
            writer.writeJson(400, errorJson("No user message", "invalid_request_error"))
            return
        }
        val stream = body.optBoolean("stream", false)
        val model = body.optString("model", settings.modelName)
        val useSearch = model == SettingsStore.DEFAULT_MODEL_SEARCH || settings.useSearch
        val id = "chatcmpl-" + UUID.randomUUID().toString().replace("-", "").take(24)
        val created = System.currentTimeMillis() / 1000

        if (!stream) {
            try {
                val reply = kimi.chat(prompt, useSearch)
                writer.writeJson(200, completionJson(id, created, model, reply))
            } catch (t: Throwable) {
                Logger.log("请求失败: ${t.message}")
                writer.writeJson(500, errorJson(t.message ?: "upstream error", "api_error"))
            }
            return
        }

        // SSE 流式
        writer.beginChunked()
        try {
            writer.writeChunk(sseChunk(id, created, model, JSONObject().apply { put("role", "assistant") }))
            val reply = kimi.chat(prompt, useSearch) { delta ->
                if (delta.isNotEmpty()) {
                    runCatching {
                        writer.writeChunk(sseChunk(id, created, model, JSONObject().apply { put("content", delta) }))
                    }
                }
            }
            if (reply.isEmpty()) {
                writer.writeChunk(sseChunk(id, created, model, JSONObject().apply { put("content", "") }))
            }
            writer.writeChunk(sseChunk(id, created, model, JSONObject(), "stop"))
            writer.writeChunk("data: [DONE]\n\n")
        } catch (t: Throwable) {
            Logger.log("流式请求失败: ${t.message}")
            writer.writeChunk(sseError(t.message ?: "upstream error"))
        } finally {
            runCatching { writer.endChunked() }
        }
    }
}
