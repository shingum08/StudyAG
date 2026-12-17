package com.studybuddy.probe

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 같이 보기 한 번(영상 한 편)의 AI 작업을 맡는다.
 * - 초보자 해설: 누르면 모으던 소리를 바로 받아쓰고, 최근 3분 + 챕터 요약 + 프로필(+화면)을 '무거운 모델'에 보낸다.
 * - 챕터 요약: 받아쓴 글이 4분 쌓일 때마다 '가벼운 모델'로 자동 요약.
 * - 압축 노트: 챕터 요약과 해설 카드를 모아 '무거운 모델'로 정리하고 파일로 저장.
 * AI 선택: claude(모두 Claude) · gemini(모두 Gemini 무료 등급) · mix(해설·노트는 Claude, 챕터·번역은 Gemini)
 */
class Session(
    private val ctx: Context,
    private val store: TranscriptStore,
    private val nowSec: () -> Double,
    private val flush: () -> Unit,
    private val awaitIdle: (Long) -> Boolean,
    private val grabScreen: ((String?) -> Unit) -> Unit,
) {
    data class Chapter(val start: Double, val end: Double, val text: String)
    data class Card(val at: Double, val title: String, val text: String)

    private val prefs = ctx.getSharedPreferences("probe", Context.MODE_PRIVATE)
    private val userExec = Executors.newSingleThreadExecutor()
    private val chapterExec = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    private val chapterRunning = AtomicBoolean(false)
    private val chapters = ArrayList<Chapter>()
    private val cards = ArrayList<Card>()
    private var note: String? = null
    @Volatile private var chapterEnd = 0.0
    @Volatile private var dirty = false
    private val startedAt = Date()

    private val sonnet get() = prefs.getString("sonnetModel", "claude-sonnet-5-5")!!.trim()
    private val haiku get() = prefs.getString("haikuModel", "claude-haiku-5-5")!!.trim()
    private val geminiMain get() = prefs.getString("geminiMainModel", "gemini-3.5-flash")!!.trim()
    private val geminiLight get() = prefs.getString("geminiLightModel", "gemini-3.1-flash-lite")!!.trim()
    private val provider get() = prefs.getString("provider", "claude")!!

    /** 어떤 서비스의 어떤 모델로 부를지 */
    private class Route(val client: LlmClient, val model: String, val isGemini: Boolean)

    private fun route(heavy: Boolean, silent: Boolean = false): Route? {
        val useGemini = when (provider) {
            "gemini" -> true
            "mix" -> !heavy
            else -> false
        }
        val key = if (useGemini) Secrets.key(ctx, "gemini") else Secrets.apiKey(ctx)
        if (key.isNullOrBlank()) {
            if (!silent) {
                val which = if (useGemini) "Gemini" else "Claude"
                CaptureState.update { it.copy(busy = null, cardTitle = "설정 필요", card = "$which API 키가 없습니다. 앱 화면의 'AI 연결'에서 키를 저장하세요.") }
            }
            return null
        }
        return if (useGemini) Route(GeminiClient(key), if (heavy) geminiMain else geminiLight, true)
        else Route(ClaudeClient(key), if (heavy) sonnet else haiku, false)
    }
    private val profile get() = prefs.getString("profile", Prompts.DEFAULT_PROFILE)!!.ifBlank { Prompts.DEFAULT_PROFILE }
    private val autoChapters get() = prefs.getBoolean("autoChapters", true)

    private fun mmss(t: Double) = String.format(Locale.US, "%d:%02d", (t / 60).toInt(), (t % 60).toInt())

    private fun chaptersText(): String = synchronized(chapters) {
        if (chapters.isEmpty()) "(아직 없음)" else chapters.joinToString("\n\n") { "[${mmss(it.start)}~${mmss(it.end)}]\n${it.text}" }
    }

    private fun recordUsage(u: ClaudeClient.Usage, label: String, model: String) {
        runCatching { UsageLog.add(ctx, label, model, u) }
        val usd = UsageLog.costOf(model, u) ?: 0.0
        val line = "$label · 입력 ${u.input + u.cacheRead + u.cacheWrite}" +
            (if (u.cacheRead > 0) "(캐시 ${u.cacheRead})" else "") + " · 출력 ${u.output}" +
            (if (u.searches > 0) " · 검색 ${u.searches}회" else "") +
            String.format(Locale.US, " · $%.4f", usd)
        CaptureState.update {
            it.copy(lastCallTokens = line, sessionTokens = it.sessionTokens + u.total, sessionUsd = it.sessionUsd + usd)
        }
    }

    // ---------- 초보자 해설 ----------

    fun explain(withScreen: Boolean, webSearch: Boolean) {
        if (!busy.compareAndSet(false, true)) return
        userExec.submit {
            try {
                val r = route(heavy = true) ?: return@submit
                val search = webSearch && !r.isGemini   // 최신 정보 확인은 Claude 전용
                CaptureState.update { it.copy(busy = "방금 들은 말 받아쓰는 중…", cardTitle = "초보자 해설", card = "") }
                flush()
                awaitIdle(8_000)
                val now = nowSec()
                val recent = store.recentForPrompt(now, 180.0)
                if (recent.isBlank()) {
                    CaptureState.update { it.copy(busy = null, card = "아직 받아쓴 내용이 없어요. 강의를 조금 더 들은 뒤 다시 눌러 주세요.") }
                    return@submit
                }
                var image: String? = null
                if (withScreen) {
                    CaptureState.update { it.copy(busy = "화면 보는 중…") }
                    val latch = CountDownLatch(1)
                    grabScreen { b64 -> image = b64; latch.countDown() }
                    latch.await(3, TimeUnit.SECONDS)
                }
                val content = JSONArray()
                image?.let { content.put(ClaudeClient.jpeg(it)) }
                content.put(
                    ClaudeClient.text(
                        "[내 프로필]\n$profile\n\n[지금까지 흐름]\n${chaptersText()}\n\n[최근 받아쓴 글]\n$recent" +
                            (if (image != null) "\n\n[화면] 위 이미지가 지금 화면입니다." else "") +
                            (if (withScreen && image == null) "\n\n(화면 캡처에 실패해 화면 없이 설명합니다.)" else ""),
                    ),
                )
                CaptureState.update { it.copy(busy = if (search) "최신 정보 확인하며 쓰는 중…" else "설명 쓰는 중…") }
                val system = Prompts.EXPLAIN + (if (search) Prompts.WEB_SEARCH_NOTE else "")
                val (text, usage) = r.client.stream(r.model, system, content, 1400, search) { partial ->
                    CaptureState.update { it.copy(card = partial) }
                }
                synchronized(cards) { cards.add(Card(now, "초보자 해설", text)) }
                dirty = true
                recordUsage(usage, "해설", r.model)
                val tail = if (webSearch && r.isGemini) "\n\n(Gemini 무료 등급에서는 '최신 정보 확인'을 쓸 수 없어 영상 내용만으로 설명했어요.)" else ""
                CaptureState.update { it.copy(busy = null, card = text + tail) }
            } catch (e: Exception) {
                CaptureState.update { it.copy(busy = null, card = "해설을 받지 못했어요.\n${e.message}") }
            } finally {
                busy.set(false)
            }
        }
    }

    // ---------- 번역 ----------

    fun translate() {
        if (!busy.compareAndSet(false, true)) return
        userExec.submit {
            try {
                val r = route(heavy = false) ?: return@submit
                CaptureState.update { it.copy(busy = "방금 들은 말 받아쓰는 중…", cardTitle = "번역", card = "") }
                flush()
                awaitIdle(8_000)
                val now = nowSec()
                val recent = store.textBetween(now - 120.0, now + 1.0)
                if (recent.isBlank()) {
                    CaptureState.update { it.copy(busy = null, card = "아직 받아쓴 내용이 없어요.") }
                    return@submit
                }
                CaptureState.update { it.copy(busy = "번역하는 중…") }
                val (text, usage) = r.client.stream(r.model, Prompts.TRANSLATE, JSONArray().put(ClaudeClient.text(recent)), 1200) { partial ->
                    CaptureState.update { it.copy(card = partial) }
                }
                recordUsage(usage, "번역", r.model)
                CaptureState.update { it.copy(busy = null, card = text) }
            } catch (e: Exception) {
                CaptureState.update { it.copy(busy = null, card = "번역을 받지 못했어요.\n${e.message}") }
            } finally {
                busy.set(false)
            }
        }
    }

    // ---------- 챕터 요약 (자동) ----------

    fun onTranscriptAdded() {
        if (!autoChapters) return
        val end = store.lastEnd()
        if (end - chapterEnd >= 240.0 && chapterRunning.compareAndSet(false, true)) {
            val from = chapterEnd
            chapterExec.submit {
                try { makeChapter(from, end) } finally { chapterRunning.set(false) }
            }
        }
    }

    private fun makeChapter(from: Double, to: Double) {
        val text = store.textBetween(from, to)
        chapterEnd = to
        if (text.length < 40) return
        val r = route(heavy = false, silent = true) ?: return
        try {
            val (summary, usage) = r.client.stream(r.model, Prompts.CHAPTER, JSONArray().put(ClaudeClient.text(text)), 400)
            synchronized(chapters) { chapters.add(Chapter(from, to, summary)) }
            dirty = true
            recordUsage(usage, "챕터", r.model)
            CaptureState.update { it.copy(chapters = chapters.size) }
        } catch (e: Exception) {
            CaptureState.update { it.copy(lastCallTokens = "챕터 요약 실패: ${e.message}") }
        }
    }

    // ---------- 압축 노트 ----------

    fun makeNote() {
        if (!busy.compareAndSet(false, true)) return
        userExec.submit {
            try {
                val r = route(heavy = true) ?: return@submit
                CaptureState.update { it.copy(busy = "남은 부분 정리하는 중…", cardTitle = "압축 노트", card = "") }
                flush()
                awaitIdle(8_000)
                // 마지막 챕터 이후 남은 부분도 챕터로 정리
                chapterExec.submit { }.get(60, TimeUnit.SECONDS)
                val end = store.lastEnd()
                if (end - chapterEnd >= 20.0) chapterExec.submit { makeChapter(chapterEnd, end) }.get(60, TimeUnit.SECONDS)
                if (synchronized(chapters) { chapters.isEmpty() }) {
                    CaptureState.update { it.copy(busy = null, card = "아직 정리할 내용이 부족해요. 강의를 조금 더 들은 뒤 눌러 주세요.") }
                    return@submit
                }
                val cardsText = synchronized(cards) {
                    if (cards.isEmpty()) "(없음)" else cards.joinToString("\n\n") { "[${mmss(it.at)}] ${it.text}" }
                }
                CaptureState.update { it.copy(busy = "압축 노트 쓰는 중…") }
                val input = "[내 프로필]\n$profile\n\n[챕터 요약]\n${chaptersText()}\n\n[시청 중 요청한 해설 카드]\n$cardsText"
                val (text, usage) = r.client.stream(r.model, Prompts.NOTE, JSONArray().put(ClaudeClient.text(input)), 2500) { partial ->
                    CaptureState.update { it.copy(card = partial) }
                }
                note = text
                dirty = true
                recordUsage(usage, "압축노트", r.model)
                val saved = saveNoteFile()
                CaptureState.update { it.copy(busy = null, card = text, noteSavedTo = saved) }
            } catch (e: Exception) {
                CaptureState.update { it.copy(busy = null, card = "압축 노트를 만들지 못했어요.\n${e.message}") }
            } finally {
                busy.set(false)
            }
        }
    }

    /** 노트 파일 저장: 압축 노트, 챕터 요약, 해설 카드만. 받아쓴 원문은 저장하지 않는다. */
    fun saveNoteFile(): String? {
        if (!dirty) return null
        val hasAny = synchronized(chapters) { chapters.isNotEmpty() } || synchronized(cards) { cards.isNotEmpty() } || note != null
        if (!hasAny) return null
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(startedAt)
        val md = buildString {
            appendLine("# 같이 보기 노트 · $stamp")
            appendLine()
            note?.let { appendLine("## 압축 노트"); appendLine(); appendLine(it); appendLine() }
            synchronized(chapters) {
                if (chapters.isNotEmpty()) {
                    appendLine("## 챕터 요약"); appendLine()
                    chapters.forEach { appendLine("### ${mmss(it.start)}~${mmss(it.end)}"); appendLine(it.text); appendLine() }
                }
            }
            synchronized(cards) {
                if (cards.isNotEmpty()) {
                    appendLine("## 해설 카드"); appendLine()
                    cards.forEach { appendLine("### ${mmss(it.at)} ${it.title}"); appendLine(it.text); appendLine() }
                }
            }
        }
        return try {
            val name = "note_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(startedAt) + ".md"
            val resolver = ctx.contentResolver
            val rel = Environment.DIRECTORY_DOWNLOADS + "/StudyProbe/notes"
            // 같은 이름이 있으면 지우고 다시 쓴다 (노트 갱신)
            runCatching {
                resolver.delete(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?",
                    arrayOf(name, "$rel%"),
                )
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/markdown")
                put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)!!.use { it.write(md.toByteArray()) }
            dirty = false
            "다운로드/StudyProbe/notes/$name"
        } catch (e: Exception) {
            null
        }
    }

    fun shutdown() {
        userExec.shutdownNow()
        chapterExec.shutdownNow()
    }
}
