package com.studybuddy.probe

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Claude 호출 한 번마다 토큰 사용량을 폰 안 파일(usage.jsonl)에 한 줄씩 남긴다.
 * Console 잔액은 다른 작업과 섞이므로, 이 앱이 쓴 양만 따로 보기 위한 기록이다.
 * 예상 비용 = 앱이 센 토큰 × 공개 가격(2026-12 기준). 실제 청구와 조금 다를 수 있다.
 * Gemini는 무료 등급 기준이라 0원으로 계산한다.
 */
object UsageLog {

    data class Entry(
        val time: Long,
        val feature: String,
        val model: String,
        val input: Int,
        val cacheRead: Int,
        val cacheWrite: Int,
        val output: Int,
        val searches: Int,
    ) {
        val tokens get() = input + cacheRead + cacheWrite + output
        val cost: Double? get() = costOf(this)
    }

    /** 백만 토큰당 달러: 입력, 캐시 쓰기(5분), 캐시 읽기, 출력 */
    private data class Price(val input: Double, val write: Double, val read: Double, val output: Double)

    private val prices = listOf(
        "claude-sonnet-5-5" to Price(2.0, 2.5, 0.10, 10.0),
        "claude-haiku-5-5" to Price(0.10, 0.125, 0.01, 0.50),
    )
    private val haikuLong = Price(0.50, 0.625, 0.05, 2.50) // Haiku 5.5, 프롬프트 10만 토큰 초과
    private const val SEARCH_USD = 0.01                    // 웹 검색 1회

    private fun file(ctx: Context) = File(ctx.filesDir, "usage.jsonl")

    @Synchronized
    fun add(ctx: Context, feature: String, model: String, u: ClaudeClient.Usage) {
        val line = JSONObject()
            .put("t", System.currentTimeMillis())
            .put("f", feature).put("m", model)
            .put("i", u.input).put("r", u.cacheRead).put("w", u.cacheWrite)
            .put("o", u.output).put("s", u.searches)
        file(ctx).appendText(line.toString() + "\n")
    }

    @Synchronized
    fun load(ctx: Context): List<Entry> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        return f.readLines().mapNotNull { l ->
            try {
                val j = JSONObject(l)
                Entry(j.getLong("t"), j.getString("f"), j.getString("m"), j.optInt("i"), j.optInt("r"), j.optInt("w"), j.optInt("o"), j.optInt("s"))
            } catch (_: Exception) { null }
        }
    }

    @Synchronized
    fun clear(ctx: Context) {
        file(ctx).delete()
    }

    fun costOf(e: Entry): Double? {
        // Gemini 무료 등급은 0원 (유료 등급 결제를 연결했다면 실제 청구는 다름)
        if (e.model.startsWith("gemini")) return 0.0
        var p = prices.firstOrNull { e.model.startsWith(it.first) }?.second ?: return null
        val prompt = e.input + e.cacheRead + e.cacheWrite
        if (e.model.startsWith("claude-haiku-5-5") && prompt > 100_000) p = haikuLong
        return (e.input * p.input + e.cacheWrite * p.write + e.cacheRead * p.read + e.output * p.output) / 1_000_000.0 +
            e.searches * SEARCH_USD
    }

    fun costOf(model: String, u: ClaudeClient.Usage): Double? =
        costOf(Entry(0, "", model, u.input, u.cacheRead, u.cacheWrite, u.output, u.searches))
}
