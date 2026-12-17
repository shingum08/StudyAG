package com.studybuddy.probe

import android.os.SystemClock
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.min

/**
 * 받아쓰기 전용 스레드.
 * 캡처 쪽이 말이 끊기는 지점에서 잘라 보낸 8~12초 덩어리를 Whisper로 받아쓰고,
 * 결과를 최근 90초 링버퍼(TranscriptStore)에 넣는다.
 */
class Transcriber(
    private val modelPath: String,
    private val lang: String,       // "auto" | "ko" | "en"
    private val fastMode: Boolean,  // audio_ctx를 덩어리 길이에 맞춰 줄임
    private val store: TranscriptStore,
    private val threads: Int,
    private val onAdded: () -> Unit,
) : Thread("transcriber") {

    class Chunk(val startSec: Double, val endSec: Double, val pcm: ShortArray)

    private val queue = ArrayBlockingQueue<Chunk>(3)
    @Volatile private var alive = true
    private val pending = java.util.concurrent.atomic.AtomicInteger(0)

    // 무음·잡음 구간에서 Whisper가 자주 지어내는 문장
    private val hallucinations = listOf(
        "시청해주셔서 감사합니다", "시청해 주셔서 감사합니다", "구독과 좋아요", "감사합니다.",
        "MBC 뉴스", "Thank you for watching", "Thanks for watching", "Subtitles by",
    )

    fun offer(chunk: Chunk) {
        pending.incrementAndGet()
        if (!queue.offer(chunk)) {
            if (queue.poll() != null) pending.decrementAndGet()  // 너무 밀리면 가장 오래된 덩어리를 버림
            queue.offer(chunk)
            CaptureState.update { it.copy(dropped = it.dropped + 1) }
        }
    }

    /** 밀린 덩어리를 다 받아쓸 때까지 기다린다 (해설 버튼을 눌렀을 때). */
    fun awaitIdle(timeoutMs: Long): Boolean {
        val until = SystemClock.elapsedRealtime() + timeoutMs
        while (SystemClock.elapsedRealtime() < until) {
            if (pending.get() <= 0) return true
            try { sleep(100) } catch (_: InterruptedException) { return false }
        }
        return false
    }

    fun shutdown() {
        alive = false
        interrupt()
    }

    override fun run() {
        CaptureState.update { it.copy(modelStatus = "모델 불러오는 중…", modelReady = false) }
        val t0 = SystemClock.elapsedRealtime()
        val ctx = try { WhisperLib.initContext(modelPath) } catch (e: Throwable) { 0L }
        if (ctx == 0L) {
            CaptureState.update { it.copy(modelStatus = "모델을 불러오지 못했습니다. 다시 내려받아 보세요.") }
            return
        }
        val loadSec = (SystemClock.elapsedRealtime() - t0) / 1000.0
        CaptureState.update {
            it.copy(modelStatus = String.format("모델 준비됨 (%.1f초, 스레드 %d)", loadSec, threads), modelReady = true)
        }
        try {
            while (alive) {
                val c = try { queue.poll(500, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { null } ?: continue
                try { process(ctx, c) } finally { pending.decrementAndGet() }
            }
        } finally {
            WhisperLib.freeContext(ctx)
            CaptureState.update { it.copy(modelReady = false, modelStatus = "모델 해제됨") }
        }
    }

    private fun process(ctx: Long, c: Chunk) {
        val audio = FloatArray(c.pcm.size) { c.pcm[it] / 32768f }
        val seconds = c.pcm.size / 16000.0
        val audioCtx = if (fastMode) min(1500, (seconds * 50).toInt() + 64) else 0
        val t0 = SystemClock.elapsedRealtime()
        val raw = WhisperLib.transcribe(ctx, threads, audio, lang, audioCtx)
        val ms = SystemClock.elapsedRealtime() - t0
        val nl = raw.indexOf('\n')
        val code = if (nl > 0) raw.substring(0, nl) else "?"
        val text = (if (nl >= 0) raw.substring(nl + 1) else "").trim()
        val keep = text.isNotEmpty() && hallucinations.none { text.trim().trimEnd('.') == it.trimEnd('.') }
        if (keep) store.add(c.startSec, c.endSec, text)
        val rendered = store.render(c.endSec)
        CaptureState.update {
            it.copy(
                lang = code,
                lastProcMs = ms,
                lastChunkMs = (seconds * 1000).toLong(),
                chunks = it.chunks + 1,
                transcript = rendered,
            )
        }
        if (keep) onAdded()
    }
}
