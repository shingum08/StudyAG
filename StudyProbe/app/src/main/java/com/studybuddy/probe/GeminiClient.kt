package com.studybuddy.probe

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Gemini API 스트리밍 클라이언트 (streamGenerateContent, SSE). 외부 라이브러리 없음.
 * 입력은 Claude 형식 content 배열(text / image 블록)을 그대로 받아 Gemini parts로 바꾼다.
 * 무료 등급에서 보낸 내용은 구글이 제품 개선에 쓸 수 있다 → 화면에서 사용자에게 알린다.
 */
class GeminiClient(private val apiKey: String) : LlmClient {

    override fun stream(
        model: String,
        system: String,
        userContent: JSONArray,
        maxTokens: Int,
        webSearch: Boolean,
        onText: (String) -> Unit,
    ): Pair<String, ClaudeClient.Usage> {
        return try {
            call(model, system, userContent, maxTokens, thinkingLow = true, onText)
        } catch (e: ClaudeClient.ApiException) {
            // 모델이 thinkingLevel을 받지 않으면 생각 설정 없이 한 번 더
            if (e.message?.contains("thinking", ignoreCase = true) == true) {
                call(model, system, userContent, maxTokens, thinkingLow = false, onText)
            } else throw e
        }
    }

    private fun call(
        model: String,
        system: String,
        userContent: JSONArray,
        maxTokens: Int,
        thinkingLow: Boolean,
        onText: (String) -> Unit,
    ): Pair<String, ClaudeClient.Usage> {
        val parts = JSONArray()
        for (i in 0 until userContent.length()) {
            val b = userContent.getJSONObject(i)
            when (b.optString("type")) {
                "text" -> parts.put(JSONObject().put("text", b.getString("text")))
                "image" -> {
                    val src = b.getJSONObject("source")
                    parts.put(
                        JSONObject().put(
                            "inlineData",
                            JSONObject().put("mimeType", src.getString("media_type")).put("data", src.getString("data")),
                        ),
                    )
                }
            }
        }
        val gen = JSONObject().put("maxOutputTokens", maxTokens + if (thinkingLow) 1024 else 0)
        if (thinkingLow) gen.put("thinkingConfig", JSONObject().put("thinkingLevel", "low"))
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", gen)

        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:streamGenerateContent?alt=sse")
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 15_000
        conn.readTimeout = 90_000
        conn.setRequestProperty("x-goog-api-key", apiKey)
        conn.setRequestProperty("content-type", "application/json")
        conn.outputStream.use { it.write(body.toString().toByteArray()) }

        val code = conn.responseCode
        if (code !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.readText().orEmpty()
            throw ClaudeClient.ApiException(explainError(code, err))
        }

        val text = StringBuilder()
        val usage = ClaudeClient.Usage()
        var blocked: String? = null
        BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { r ->
            while (true) {
                val line = r.readLine() ?: break
                if (!line.startsWith("data:")) continue
                val ev = try { JSONObject(line.substring(5).trim()) } catch (_: Exception) { continue }
                ev.optJSONArray("candidates")?.optJSONObject(0)?.let { cand ->
                    val ps = cand.optJSONObject("content")?.optJSONArray("parts")
                    if (ps != null) {
                        for (i in 0 until ps.length()) {
                            val p = ps.getJSONObject(i)
                            if (p.optBoolean("thought")) continue
                            val t = p.optString("text")
                            if (t.isNotEmpty()) {
                                text.append(t)
                                onText(text.toString())
                            }
                        }
                    }
                    val fr = cand.optString("finishReason")
                    if (fr == "SAFETY" || fr == "RECITATION" || fr == "PROHIBITED_CONTENT") blocked = fr
                }
                ev.optJSONObject("usageMetadata")?.let { u ->
                    usage.input = u.optInt("promptTokenCount")
                    usage.cacheRead = u.optInt("cachedContentTokenCount")
                    usage.input -= usage.cacheRead
                    usage.output = u.optInt("candidatesTokenCount") + u.optInt("thoughtsTokenCount")
                }
            }
        }
        conn.disconnect()
        if (text.isEmpty() && blocked != null) {
            throw ClaudeClient.ApiException("Gemini가 답을 멈췄습니다 ($blocked). 다른 구간에서 다시 눌러 보세요.")
        }
        return text.toString().trim() to usage
    }

    private fun explainError(code: Int, raw: String): String {
        val msg = try { JSONObject(raw).optJSONObject("error")?.optString("message") } catch (_: Exception) { null } ?: raw.take(200)
        return when (code) {
            400 -> if (msg.contains("API key", true)) "Gemini API 키가 올바르지 않습니다. 설정에서 다시 입력하세요." else "Gemini 요청 오류 (400): $msg"
            403 -> "Gemini 권한 오류 (403): $msg"
            404 -> "Gemini 모델 이름을 찾을 수 없습니다 (404). 고급 설정에서 모델 이름을 확인하세요: $msg"
            429 -> "Gemini 무료 등급 한도에 걸렸습니다 (분당 또는 하루 요청 수). 잠시 뒤 다시 시도하세요."
            500, 503 -> "Gemini 서버가 바쁩니다 ($code). 잠시 뒤 다시 시도하세요."
            else -> "Gemini 오류 $code: $msg"
        }
    }
}
