package com.studybuddy.probe

import android.os.Handler
import android.os.Looper
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

/** 캡처 서비스·받아쓰기·Claude·위젯·화면이 함께 보는 상태. */
object CaptureState {

    data class Snapshot(
        val running: Boolean = false,
        val youtubeOnly: Boolean = true,
        val seconds: Long = 0,
        val soundSeconds: Long = 0,
        val levelDb: Double = -96.0,
        val peakDb: Double = -96.0,
        val message: String = "대기 중",
        val modelStatus: String = "모델 미적재",
        val modelReady: Boolean = false,
        val lang: String = "-",
        val lastProcMs: Long = 0,
        val lastChunkMs: Long = 0,
        val chunks: Int = 0,
        val dropped: Int = 0,
        val transcript: String = "",
        // 3주차: Claude
        val busy: String? = null,          // "방금 들은 말 받아쓰는 중…" 등 진행 표시
        val cardTitle: String = "",        // "초보자 해설", "번역", "압축 노트"
        val card: String = "",             // Claude가 쓴 글 (스트리밍 중 계속 갱신)
        val chapters: Int = 0,
        val lastCallTokens: String = "",
        val sessionTokens: Int = 0,
        val sessionUsd: Double = 0.0,
        val noteSavedTo: String? = null,
    )

    @Volatile
    var snapshot = Snapshot()
        private set

    private val listeners = CopyOnWriteArraySet<(Snapshot) -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun update(change: (Snapshot) -> Snapshot) {
        val next = synchronized(this) {
            snapshot = change(snapshot)
            snapshot
        }
        main.post { listeners.forEach { it(next) } }
    }

    fun observe(listener: (Snapshot) -> Unit) {
        listeners.add(listener)
        listener(snapshot)
    }

    fun remove(listener: (Snapshot) -> Unit) {
        listeners.remove(listener)
    }
}

/**
 * 받아쓴 글 보관소. 오디오는 보관하지 않는다.
 * - 화면에는 최근 90초만 보여 준다.
 * - Claude에는 최근 약 3분, 챕터 요약에는 해당 구간 글을 보낸다.
 * - 같이 보기를 멈추면 메모리에서 사라진다 (노트 파일에는 요약과 해설만 저장).
 */
class TranscriptStore {
    data class Seg(val start: Double, val end: Double, val text: String)

    private val segs = ArrayList<Seg>()

    @Synchronized
    fun add(start: Double, end: Double, text: String) {
        segs.add(Seg(start, end, text))
    }

    @Synchronized
    fun lastEnd(): Double = segs.lastOrNull()?.end ?: 0.0

    /** 위젯 자막: 최근 windowSec초. 문장이 덩어리 경계에서 끊기면 줄을 바꾸지 않고 이어 붙인다. */
    @Synchronized
    fun render(now: Double, windowSec: Double = 90.0): String {
        val sb = StringBuilder()
        var prev: Seg? = null
        for (s in segs) {
            if (s.end < now - windowSec) continue
            val continues = prev != null && !endsSentence(prev.text)
            if (continues) {
                sb.append(' ').append(s.text)
            } else {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(String.format(Locale.US, "%d:%02d  ", (s.start / 60).toInt(), (s.start % 60).toInt())).append(s.text)
            }
            prev = s
        }
        return sb.toString()
    }

    /** Claude용: 최근 windowSec초, 각 줄 앞에 [n초 전] */
    @Synchronized
    fun recentForPrompt(now: Double, windowSec: Double = 180.0): String =
        segs.filter { it.end >= now - windowSec }
            .joinToString("\n") { "[${(now - it.start).toInt()}초 전] ${it.text}" }

    @Synchronized
    fun textBetween(from: Double, to: Double): String =
        segs.filter { it.start >= from && it.start < to }.joinToString(" ") { it.text }

    private fun endsSentence(t: String): Boolean {
        val s = t.trimEnd()
        return s.endsWith(".") || s.endsWith("?") || s.endsWith("!") || s.endsWith("다") || s.endsWith("요")
    }
}
