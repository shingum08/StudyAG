package com.studybuddy.probe

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Claude Messages API 스트리밍 클라이언트 (외부 라이브러리 없음).
 * 호출한 스레드에서 실행되므로 반드시 백그라운드 스레드에서 부른다.
 */
class ClaudeClient(private val apiKey: String) : LlmClient {

    data class Usage(
        var input: Int = 0,
        var output: Int = 0,
        var cacheRead: Int = 0,
        var cacheWrite: Int = 0,
        var searches: Int = 0,
    ) {
        val total get() = input + output + cacheRead + cacheWrite
    }

    class ApiException(message: String) : Exception(message)

    /**
     * @param userContent 사용자 메시지 content 배열 (text, image 블록)
     * @param onText 글자가 도착할 때마다 지금까지 받은 전체 글
     * @return 완성된 글과 사용량
     */
    override fun stream(
        model: String,
        system: String,
        userContent: JSONArray,
        maxTokens: Int,
        webSearch: Boolean,
        onText: (String) -> Unit,
    ): Pair<String, Usage> {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", maxTokens)
            .put("stream", true)
            .put(
                "system",
                JSONArray().put(
                    JSONObject().put("type", "text").put("text", system)
                        .put("cache_control", JSONObject().put("type", "ephemeral")),
                ),
            )
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", userContent)))
        if (webSearch) {
            body.put(
                "tools",
                JSONArray().put(JSONObject().put("type", "web_search_20250305").put("name", "web_search").put("max_uses", 2)),
            )
        }

        val conn = URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 15_000
        conn.readTimeout = 90_000
        conn.setRequestProperty("x-api-key", apiKey)
        conn.setRequestProperty("anthropic-version", "2023-06-01")
        conn.setRequestProperty("content-type", "application/json")
        conn.setRequestProperty("accept", "text/event-stream")
        conn.outputStream.use { it.write(body.toString().toByteArray()) }

        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.readText().orEmpty()
            throw ApiException(explainError(code, err))
        }

        val text = StringBuilder()
        val usage = Usage()
        BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { r ->
            while (true) {
                val line = r.readLine() ?: break
                if (!line.startsWith("data:")) continue
                val ev = try { JSONObject(line.substring(5).trim()) } catch (_: Exception) { continue }
                when (ev.optString("type")) {
                    "message_start" -> ev.optJSONObject("message")?.optJSONObject("usage")?.let { readUsage(it, usage) }
                    "content_block_start" -> {
                        // 웹 검색 블록과 다음 글 블록 사이에 줄바꿈
                        val t = ev.optJSONObject("content_block")?.optString("type")
                        if (t == "text" && text.isNotEmpty() && !text.endsWith("\n")) text.append("\n")
                    }
                    "content_block_delta" -> {
                        val d = ev.optJSONObject("delta") ?: continue
                        if (d.optString("type") == "text_delta") {
                            text.append(d.optString("text"))
                            onText(text.toString())
                        }
                    }
                    "message_delta" -> ev.optJSONObject("usage")?.let { readUsage(it, usage) }
                    "error" -> throw ApiException("스트림 오류: " + ev.optJSONObject("error")?.optString("message"))
                }
            }
        }
        conn.disconnect()
        return text.toString().trim() to usage
    }

    private fun readUsage(u: JSONObject, usage: Usage) {
        if (u.has("input_tokens")) usage.input = u.optInt("input_tokens")
        if (u.has("output_tokens")) usage.output = u.optInt("output_tokens")
        if (u.has("cache_read_input_tokens")) usage.cacheRead = u.optInt("cache_read_input_tokens")
        if (u.has("cache_creation_input_tokens")) usage.cacheWrite = u.optInt("cache_creation_input_tokens")
        u.optJSONObject("server_tool_use")?.let { usage.searches = it.optInt("web_search_requests") }
    }

    private fun explainError(code: Int, raw: String): String {
        val msg = try { JSONObject(raw).optJSONObject("error")?.optString("message") } catch (_: Exception) { null } ?: raw.take(200)
        return when (code) {
            401 -> "API 키가 올바르지 않습니다 (401). 설정에서 키를 다시 입력하세요."
            403 -> "권한이 없습니다 (403): $msg"
            404 -> "모델 이름을 찾을 수 없습니다 (404): $msg"
            429 -> "요청이 너무 많거나 한도를 넘었습니다 (429). 잠시 뒤 다시 시도하세요."
            400 -> if (msg.contains("credit", true)) "API 크레딧이 부족합니다. Console에서 충전하세요." else "요청 오류 (400): $msg"
            529, 503 -> "Claude 서버가 바쁩니다 ($code). 잠시 뒤 다시 시도하세요."
            else -> "오류 $code: $msg"
        }
    }

    companion object {
        fun text(s: String): JSONObject = JSONObject().put("type", "text").put("text", s)
        fun jpeg(base64: String): JSONObject = JSONObject().put("type", "image").put(
            "source",
            JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", base64),
        )
    }
}
