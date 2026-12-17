package com.studybuddy.probe

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * '같이 보기' 서비스 (2주차).
 * YouTube 소리 캡처 → 말이 끊기는 지점에서 8~12초 덩어리로 자르기 → Whisper 받아쓰기 → 최근 90초 자막을 위젯에 표시.
 * 오디오는 저장하지 않는다. 받아쓴 글도 최근 90초만 메모리에 둔다.
 */
class CaptureService : Service() {

    companion object {
        const val ACTION_START = "com.studybuddy.probe.START"
        const val ACTION_STOP = "com.studybuddy.probe.STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        const val EXTRA_YT_ONLY = "yt_only"
        const val EXTRA_MODEL = "model"
        const val EXTRA_LANG = "lang"
        const val EXTRA_FAST = "fast"
        const val YOUTUBE_PACKAGE = "com.google.android.youtube"

        private const val CHANNEL_ID = "capture"
        private const val NOTIF_ID = 7
        private const val SR = 16_000
        private const val SOUND_THRESHOLD_DB = -55.0  // 1초 평균이 이보다 크면 "소리 있음"
        private const val PAUSE_DB = -45.0            // 100ms 구간이 이보다 작으면 말이 끊긴 것으로 봄
        private const val SILENT_CHUNK_DB = -50.0     // 덩어리 전체가 이보다 작으면 받아쓰지 않음
        private const val MIN_CHUNK = SR * 8
        private const val MAX_CHUNK = SR * 12
    }

    private var projection: MediaProjection? = null
    private var record: AudioRecord? = null
    private var worker: Thread? = null
    private var transcriber: Transcriber? = null
    private var overlay: OverlayController? = null
    private var session: Session? = null
    private var grabber: ScreenGrabber? = null
    private val store = TranscriptStore()
    @Volatile private var flushRequested = false
    @Volatile private var totalSamples = 0L
    private val main = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val stopping = AtomicBoolean(false)
    private val renderOverlay: (CaptureState.Snapshot) -> Unit = { overlay?.render(it) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAll()
                stopSelf()
            }
            ACTION_START -> {
                createChannel()
                startForeground(NOTIF_ID, buildNotification("준비 중…"), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
                val code = intent.getIntExtra(EXTRA_CODE, 0)
                val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(EXTRA_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(EXTRA_DATA)
                }
                try {
                    requireNotNull(data) { "동의 데이터가 없습니다" }
                    val model = requireNotNull(intent.getStringExtra(EXTRA_MODEL)) { "모델 경로가 없습니다" }
                    startAll(
                        code, data,
                        intent.getBooleanExtra(EXTRA_YT_ONLY, true),
                        model,
                        intent.getStringExtra(EXTRA_LANG) ?: "auto",
                        intent.getBooleanExtra(EXTRA_FAST, true),
                    )
                } catch (e: Exception) {
                    CaptureState.update { it.copy(running = false, message = "시작 실패: ${e.javaClass.simpleName}: ${e.message}") }
                    stopAll()
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission") // 화면에서 RECORD_AUDIO 허용을 먼저 확인한다
    private fun startAll(code: Int, data: Intent, ytOnly: Boolean, modelPath: String, lang: String, fast: Boolean) {
        stopping.set(false)
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val mp = mpm.getMediaProjection(code, data) ?: error("MediaProjection을 받지 못했습니다")
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (!stopping.get()) {
                    CaptureState.update { it.copy(message = "시스템이 캡처를 중지했습니다 (상단 표시줄에서 공유 중지 등)") }
                    stopAll()
                    stopSelf()
                }
            }
        }, Handler(Looper.getMainLooper()))
        projection = mp

        val config = AudioPlaybackCaptureConfiguration.Builder(mp)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
        if (ytOnly) config.addMatchingUid(packageManager.getApplicationInfo(YOUTUBE_PACKAGE, 0).uid)

        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SR)
            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
            .build()
        val minBuf = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(max(minBuf, SR * 2))
            .setAudioPlaybackCaptureConfig(config.build())
            .build()
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord 초기화 실패" }
        record = rec

        CaptureState.update {
            CaptureState.Snapshot(
                running = true,
                youtubeOnly = ytOnly,
                message = "같이 보기 중. YouTube에서 강의를 재생하고 떠 있는 AI 동그라미를 누르세요.",
            )
        }

        val prefs = getSharedPreferences("probe", MODE_PRIVATE)
        val threads = prefs.getInt("threads", 4)
        transcriber = Transcriber(modelPath, lang, fast, store, threads) { session?.onTranscriptAdded() }.also { it.start() }

        val (sw, sh) = if (Build.VERSION.SDK_INT >= 30) {
            val b = getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds
            b.width() to b.height()
        } else {
            resources.displayMetrics.widthPixels to resources.displayMetrics.heightPixels
        }
        grabber = try {
            ScreenGrabber(mp, sw, sh, resources.displayMetrics.densityDpi)
        } catch (e: Exception) { null }

        session = Session(
            this, store,
            nowSec = { totalSamples / SR.toDouble() },
            flush = { flushRequested = true },
            awaitIdle = { ms -> waitFlushed(ms) },
            grabScreen = { cb -> grabScreen(cb) },
        )

        if (Settings.canDrawOverlays(this)) {
            overlay = OverlayController(
                this,
                onStopRequested = { stopAll(); stopSelf() },
                onExplain = { screen, web -> session?.explain(screen, web) },
                onTranslate = { session?.translate() },
                onNote = { session?.makeNote() },
            ).also { it.show() }
            CaptureState.observe(renderOverlay)
        } else {
            CaptureState.update { it.copy(message = "다른 앱 위에 표시 권한이 없어 위젯 없이 받아쓰는 중입니다.") }
        }

        rec.startRecording()
        running.set(true)
        worker = Thread({ captureLoop(rec) }, "capture").also { it.start() }
    }

    private fun captureLoop(rec: AudioRecord) {
        val frame = ShortArray(SR / 10) // 100ms
        val pending = ShortArray(MAX_CHUNK + frame.size)
        var pendingCount = 0
        var pendingStart = 0L          // 덩어리 시작 시점 (샘플 번호)
        var total = 0L
        var soundSeconds = 0L
        var secSumSq = 0.0; var secCount = 0; var secPeak = 0

        while (running.get()) {
            val n = rec.read(frame, 0, frame.size)
            if (n < 0) {
                CaptureState.update { it.copy(message = "읽기 오류 코드 $n") }
                break
            }
            if (n == 0) continue

            var frameSumSq = 0.0
            for (i in 0 until n) {
                val s = frame[i].toInt()
                val sq = (s * s).toDouble()
                frameSumSq += sq; secSumSq += sq
                secPeak = max(secPeak, abs(s))
            }
            System.arraycopy(frame, 0, pending, pendingCount, n)
            pendingCount += n
            total += n
            secCount += n
            val frameDb = toDb(sqrt(frameSumSq / n))

            totalSamples = total
            // 해설 버튼을 누르면 모으던 소리를 바로 자른다
            val flushNow = flushRequested
            if (flushNow) flushRequested = false
            // 말이 끊기는 지점(8초 이후) 또는 최대 12초에서 덩어리를 자른다
            if ((flushNow && pendingCount >= SR / 2) || pendingCount >= MAX_CHUNK || (pendingCount >= MIN_CHUNK && frameDb < PAUSE_DB)) {
                val chunk = pending.copyOf(pendingCount)
                var sumSq = 0.0
                for (s in chunk) sumSq += (s * s).toDouble()
                if (toDb(sqrt(sumSq / chunk.size)) > SILENT_CHUNK_DB) {
                    transcriber?.offer(
                        Transcriber.Chunk(pendingStart / SR.toDouble(), (pendingStart + pendingCount) / SR.toDouble(), chunk),
                    )
                }
                pendingStart += pendingCount
                pendingCount = 0
            }

            if (secCount >= SR) {
                val db = toDb(sqrt(secSumSq / secCount))
                val peakDb = toDb(secPeak.toDouble())
                if (db > SOUND_THRESHOLD_DB) soundSeconds++
                val sec = total / SR
                val sound = soundSeconds
                CaptureState.update { it.copy(seconds = sec, soundSeconds = sound, levelDb = db, peakDb = peakDb) }
                if (sec % 5 == 0L) notify(String.format(Locale.US, "%d초 · 소리 %d초 · 현재 %.0f dB", sec, sound, db))
                secSumSq = 0.0; secCount = 0; secPeak = 0
            }
        }
        if (running.get()) {
            Handler(Looper.getMainLooper()).post { stopAll(); stopSelf() }
        }
    }

    /** flush 요청이 캡처 루프에 반영되고, 받아쓰기가 다 끝날 때까지 기다린다. */
    private fun waitFlushed(timeoutMs: Long): Boolean {
        val until = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (flushRequested && android.os.SystemClock.elapsedRealtime() < until) Thread.sleep(50)
        val left = until - android.os.SystemClock.elapsedRealtime()
        return left > 0 && (transcriber?.awaitIdle(left) ?: true)
    }

    /** 위젯을 잠깐 숨기고 화면을 한 장 찍는다. */
    private fun grabScreen(cb: (String?) -> Unit) {
        val g = grabber ?: return cb(null)
        main.post {
            overlay?.setHidden(true)
            main.postDelayed({
                g.grab { b64 ->
                    main.post { overlay?.setHidden(false) }
                    cb(b64)
                }
            }, 250)
        }
    }

    private fun toDb(v: Double): Double = if (v < 1.0) -96.0 else 20 * log10(v / 32768.0)

    @Synchronized
    private fun stopAll() {
        if (stopping.getAndSet(true)) return
        running.set(false)
        worker?.join(2000); worker = null
        record?.let { r -> runCatching { r.stop() }; r.release() }
        record = null
        transcriber?.shutdown(); transcriber = null
        val saved = session?.saveNoteFile()
        session?.shutdown(); session = null
        grabber?.release(); grabber = null
        runCatching { projection?.stop() }
        projection = null
        CaptureState.remove(renderOverlay)
        overlay?.hide(); overlay = null
        CaptureState.update {
            it.copy(
                running = false, busy = null,
                message = "같이 보기를 멈췄습니다. 받아쓴 원문은 지워졌습니다." +
                    (saved?.let { p -> "\n노트 저장: $p" } ?: ""),
                noteSavedTo = saved ?: it.noteSavedTo,
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "같이 보기 상태", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun buildNotification(text: String): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val open = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("같이 보기 중")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "중지", stop).build())
            .build()
    }

    private fun notify(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
    }

    override fun onDestroy() {
        stopAll()
        super.onDestroy()
    }
}
