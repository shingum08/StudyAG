package com.studybuddy.probe

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.text.InputType
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** 2주차 화면: 권한 → 모델 내려받기 → 같이 보기 시작 → YouTube에서 AI 동그라미 누르기 */
class MainActivity : Activity() {

    private companion object {
        const val REQ_PERMS = 1
        const val REQ_PROJECTION = 2
        const val HF = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/"
        val MODELS = mapOf(
            "small" to Pair("ggml-small-q5_1.bin", 190_085_487L),
            "base" to Pair("ggml-base-q5_1.bin", 59_707_625L),
        )
    }

    private val prefs by lazy { getSharedPreferences("probe", MODE_PRIVATE) }
    private lateinit var status: TextView
    private lateinit var level: ProgressBar
    private lateinit var modelInfo: TextView
    private lateinit var ytOnly: CheckBox
    private lateinit var fast: CheckBox
    private lateinit var modelGroup: RadioGroup
    private lateinit var langGroup: RadioGroup
    private lateinit var keyStatus: TextView
    private lateinit var geminiStatus: TextView
    private var mixBox: CheckBox? = null
    @Volatile private var downloading = false
    private val render: (CaptureState.Snapshot) -> Unit = { show(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad * 2)
        }
        fun text(s: String, size: Float = 15f, bold: Boolean = false) = TextView(this).apply {
            text = s; textSize = size
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, pad / 2, 0, pad / 2)
        }.also { col.addView(it) }
        fun button(s: String, onClick: () -> Unit) = Button(this).apply {
            text = s; isAllCaps = false; setOnClickListener { onClick() }
        }.also { col.addView(it) }
        fun radios(options: List<Pair<String, String>>, selected: String, key: String) = RadioGroup(this).apply {
            options.forEach { (value, label) ->
                addView(RadioButton(this@MainActivity).apply {
                    id = android.view.View.generateViewId(); text = label; tag = value
                    isChecked = value == selected
                })
            }
            setOnCheckedChangeListener { g, id ->
                prefs.edit().putString(key, g.findViewById<RadioButton>(id).tag as String).apply()
                refreshModelInfo()
            }
        }.also { col.addView(it) }

        text("같이 보기 · 0.6", 22f, true)
        text("옆에서 같이 보며 설명해 주는 해설자. 받아쓰기는 폰 안에서 하고, 🧒 초보자 해설·번역·압축 노트를 누를 때와 4분마다 챕터를 요약할 때만 고른 AI(Claude 또는 Gemini)에 글을 보냅니다. 소리는 어디로도 보내지 않습니다.", 14f)

        text("준비", 18f, true)
        button("① 권한 허용 (녹음·알림)") { requestBasicPermissions() }
        button("② 다른 앱 위에 표시 허용") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        button("③ 배터리 최적화 끄기") { openBatterySettings() }

        text("받아쓰기 모델", 18f, true)
        modelGroup = radios(
            listOf("small" to "small · 약 190MB · 한국어 정확도 높음 (권장)", "base" to "base · 약 60MB · 더 빠름"),
            prefs.getString("model", "small")!!, "model",
        )
        modelInfo = text("", 13f)
        button("④ 선택한 모델 내려받기 (Wi-Fi 권장)") { downloadModel() }

        text("강의 언어", 18f, true)
        langGroup = radios(
            listOf("auto" to "자동 감지", "ko" to "한국어", "en" to "영어"),
            prefs.getString("lang", "auto")!!, "lang",
        )
        fast = CheckBox(this).apply {
            text = "빠른 모드 (짧은 덩어리를 더 빨리 처리)"
            isChecked = prefs.getBoolean("fast", true)
            setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("fast", v).apply() }
        }.also { col.addView(it) }
        ytOnly = CheckBox(this).apply {
            text = "YouTube 소리만 듣기"
            isChecked = prefs.getBoolean("ytOnly", true)
            setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("ytOnly", v).apply() }
        }.also { col.addView(it) }

        text("AI 연결", 18f, true)
        text("어떤 사용자인지 고르면, 그에 맞는 키 만드는 곳과 입력 칸이 나옵니다. 받아쓰기는 어느 쪽이든 폰 안에서 합니다.", 13f)
        val claudePanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val geminiPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun pText(p: LinearLayout, s: String, size: Float = 13f, bold: Boolean = false) = TextView(this).apply {
            text = s; textSize = size
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setPadding(0, pad / 3, 0, pad / 3)
        }.also { p.addView(it) }
        fun pButton(p: LinearLayout, s: String, onClick: () -> Unit) = Button(this).apply {
            text = s; isAllCaps = false; setOnClickListener { onClick() }
        }.also { p.addView(it) }
        fun pLink(p: LinearLayout, label: String, url: String) = pButton(p, "🔗 $label") {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (_: Exception) {}
        }
        fun pKeyInput(p: LinearLayout, hintText: String) = EditText(this).apply {
            hint = hintText
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            isSingleLine = true
        }.also { p.addView(it) }

        RadioGroup(this).apply {
            listOf(
                "claude" to "Claude Max·Ultra·Team 구독자",
                "gemini" to "무료 사용자 (구독 없음)",
            ).forEach { (value, label) ->
                addView(RadioButton(this@MainActivity).apply {
                    id = android.view.View.generateViewId(); text = label; tag = value; textSize = 16f
                    isChecked = userType() == value
                })
            }
            setOnCheckedChangeListener { g, id ->
                prefs.edit().putString("userType", g.findViewById<RadioButton>(id).tag as String).apply()
                applyProvider()
                showPanels(claudePanel, geminiPanel)
            }
        }.also { col.addView(it) }
        col.addView(claudePanel)
        col.addView(geminiPanel)

        // ── Claude 구독자 ──
        pText(claudePanel, "Claude로 설명받기", 15f, true)
        pText(claudePanel, "구독에 포함된 월 API 크레딧(Max 월 100달러, Ultra 월 200달러)으로 씁니다. 1시간 강의에 약 0.17달러(추정)라 크레딧 안에서 충분해요. Pro·무료 요금제에는 월 크레딧이 없어 Console에서 따로 충전해야 합니다.")
        pText(claudePanel, "1단계 · 월 API 크레딧 받기 (처음 한 번)", 14f, true)
        pText(claudePanel, "Console 조직을 내 구독에 연결하면 매달 크레딧이 들어옵니다. 쓰지 않은 크레딧은 매달 사라져요.")
        pLink(claudePanel, "월 크레딧 받는 방법 (Claude 고객센터)", "https://support.claude.com/en/articles/17154008-monthly-api-credits-for-max-ultra-and-team-plans")
        pText(claudePanel, "2단계 · API 키 만들기", 14f, true)
        pText(claudePanel, "Claude Console 로그인 → '키 생성' → 이름(예: StudyProbe) → 나오는 sk-ant-… 키를 바로 복사하세요. 전체 키는 한 번만 보여 줍니다.")
        pLink(claudePanel, "Claude Console 열기 (API 키 만들기)", "https://platform.claude.com/settings/keys")
        pText(claudePanel, "3단계 · 키 붙여넣기", 14f, true)
        val keyInput = pKeyInput(claudePanel, "Claude API 키 (sk-ant-…)")
        pButton(claudePanel, "Claude 키 저장") {
            val k = keyInput.text.toString().trim()
            if (k.length < 20) { keyStatus.text = "키가 너무 짧습니다. 다시 확인해 주세요."; return@pButton }
            Secrets.saveApiKey(this, k)
            keyInput.setText("")
            refreshKeyStatus(); refreshModelInfo()
        }
        keyStatus = pText(claudePanel, "")
        pButton(claudePanel, "Claude 연결 테스트 (약 30토큰)") { testConnection() }

        // ── 무료 사용자 (Gemini) ──
        pText(geminiPanel, "Gemini 무료 등급으로 설명받기", 15f, true)
        pText(geminiPanel, "구글 Gemini의 무료 등급을 씁니다. 비용 0원, 결제 정보도 필요 없어요.")
        pText(geminiPanel, "알아 둘 점\n• 보낸 받아쓴 글·화면·프로필을 구글이 제품 개선에 쓸 수 있습니다.\n• 분당 요청 수 제한이 있어, 연달아 누르면 잠시 기다려야 할 수 있어요.\n• '최신 정보 확인'(웹 검색)은 쓸 수 없어요.\n• 설명 품질은 Claude보다 조금 떨어질 수 있습니다.")
        pText(geminiPanel, "1단계 · API 키 만들기", 14f, true)
        pText(geminiPanel, "Google AI Studio에 구글 계정으로 로그인 → 'API 키 만들기' → 키 복사.")
        pLink(geminiPanel, "Google AI Studio 열기 (API 키 만들기)", "https://aistudio.google.com/apikey")
        pText(geminiPanel, "2단계 · 키 붙여넣기", 14f, true)
        val gKeyInput = pKeyInput(geminiPanel, "Gemini API 키")
        pButton(geminiPanel, "Gemini 키 저장") {
            val k = gKeyInput.text.toString().trim()
            if (k.length < 20) { geminiStatus.text = "키가 너무 짧습니다. 다시 확인해 주세요."; return@pButton }
            Secrets.saveKey(this, "gemini", k)
            gKeyInput.setText("")
            refreshKeyStatus(); refreshModelInfo()
        }
        geminiStatus = pText(geminiPanel, "")
        pButton(geminiPanel, "Gemini 연결 테스트 (무료)") { testGemini() }

        refreshKeyStatus()
        showPanels(claudePanel, geminiPanel)
        button("📊 사용량 기록 보기") { startActivity(Intent(this, UsageActivity::class.java)) }

        text("내 프로필 ('나에게' 항목에 쓰임)", 15f, true)
        val profileInput = EditText(this).apply {
            setText(prefs.getString("profile", Prompts.DEFAULT_PROFILE))
            minLines = 2
            textSize = 14f
        }.also { col.addView(it) }
        button("프로필 저장") {
            prefs.edit().putString("profile", profileInput.text.toString().trim()).apply()
            CaptureState.update { it.copy(message = "프로필을 저장했습니다.") }
        }
        CheckBox(this).apply {
            text = "챕터 요약 자동 만들기 (4분마다, 가벼운 모델)"
            isChecked = prefs.getBoolean("autoChapters", true)
            setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("autoChapters", v).apply() }
        }.also { col.addView(it) }

        text("고급 설정", 15f, true)
        fun modelField(key: String, def: String, label: String) {
            text(label, 13f)
            val e = EditText(this).apply { setText(prefs.getString(key, def)); isSingleLine = true; textSize = 14f }
            col.addView(e)
            e.setOnFocusChangeListener { _, has -> if (!has) prefs.edit().putString(key, e.text.toString().trim().ifEmpty { def }).apply() }
        }
        mixBox = CheckBox(this).apply {
            text = "Claude 구독자: 챕터 요약·번역만 Gemini 무료로 보내 크레딧 아끼기 (Gemini 키 필요, 그 글은 구글이 제품 개선에 쓸 수 있음)"
            isChecked = prefs.getBoolean("mixGemini", false)
            setOnCheckedChangeListener { _, v ->
                prefs.edit().putBoolean("mixGemini", v).apply()
                applyProvider()
                showPanels(claudePanel, geminiPanel)
            }
        }.also { col.addView(it) }
        showPanels(claudePanel, geminiPanel)
        modelField("sonnetModel", "claude-sonnet-5-5", "Claude 해설·압축 노트 모델")
        modelField("haikuModel", "claude-haiku-5-5", "Claude 챕터 요약·번역 모델")
        modelField("geminiMainModel", "gemini-3.5-flash", "Gemini 해설·압축 노트 모델 (무료 등급 모델만)")
        modelField("geminiLightModel", "gemini-3.1-flash-lite", "Gemini 챕터 요약·번역 모델 (무료 등급 모델만)")
        text("받아쓰기 스레드 수 (S23 울트라: 4와 6 비교해 보세요)", 13f)
        RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            listOf(4, 6).forEach { n ->
                addView(RadioButton(this@MainActivity).apply {
                    id = android.view.View.generateViewId(); text = "${n}개"; tag = n
                    isChecked = prefs.getInt("threads", 4) == n
                })
            }
            setOnCheckedChangeListener { g, id -> prefs.edit().putInt("threads", g.findViewById<RadioButton>(id).tag as Int).apply() }
        }.also { col.addView(it) }

        text("실행", 18f, true)
        button("⑤ 같이 보기 시작") { startFlow() }
        button("YouTube 열기") { openYouTube() }
        button("같이 보기 중지") {
            startService(Intent(this, CaptureService::class.java).setAction(CaptureService.ACTION_STOP))
        }
        level = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 60 }
            .also { col.addView(it) }
        status = text("", 14f).apply { typeface = Typeface.MONOSPACE }

        text("테스트 방법", 18f, true)
        text(
            "1. ①②③을 한 번씩 허용하고 ④로 모델을 받습니다(처음 한 번).\n" +
                "2. ⑤를 누르고 '시작'을 누르면 화면에 AI 동그라미가 뜹니다.\n" +
                "3. YouTube에서 강의를 재생하고 동그라미를 누르면 자막 패널이 열립니다.\n" +
                "4. 모르는 말이 나오면 🧒 초보자 해설을 누르세요. 방금 들은 말까지 받아쓴 뒤 해설이 나옵니다.\n" +
                "5. '화면도 같이 보기'를 켜면 '어디를 누르라는 거야?'까지 답합니다 (토큰 약 1,000 추가).\n" +
                "6. 다 보고 나면 '압축 노트'를 누르세요. 다운로드/StudyProbe/notes에 저장됩니다. 중지할 때도 자동 저장됩니다.\n" +
                "• ②에서 스위치가 회색이면: 설정 > 애플리케이션 > 같이보기 검증 > ⋮ > '제한된 설정 허용' 후 다시 켜세요.",
            13f,
        )

        setContentView(ScrollView(this).apply { addView(col) })
        refreshModelInfo()
    }

    override fun onResume() {
        super.onResume()
        CaptureState.observe(render)
        refreshModelInfo()
    }

    override fun onPause() {
        CaptureState.remove(render)
        super.onPause()
    }

    private fun selectedModel() = prefs.getString("model", "small")!!
    private fun modelFile(key: String = selectedModel()) = File(File(filesDir, "models"), MODELS.getValue(key).first)
    private fun modelReady(key: String = selectedModel()) = modelFile(key).length() == MODELS.getValue(key).second

    private fun refreshModelInfo() {
        if (!::modelInfo.isInitialized || downloading) return
        val overlayOk = Settings.canDrawOverlays(this)
        val provider = prefs.getString("provider", "claude")
        val needClaude = provider != "gemini" && Secrets.apiKey(this).isNullOrBlank()
        val needGemini = provider != "claude" && Secrets.key(this, "gemini").isNullOrBlank()
        val aiLine = when {
            needClaude && needGemini -> "\n⚠️ AI 연결: Claude 키와 Gemini 키를 저장해 주세요 (아래 'AI 연결')"
            needClaude -> "\n⚠️ AI 연결: Claude 키를 저장해 주세요 (아래 'AI 연결')"
            needGemini -> "\n⚠️ AI 연결: Gemini 키를 저장해 주세요 (아래 'AI 연결')"
            else -> ""
        }
        modelInfo.text = (if (modelReady()) "✅ ${selectedModel()} 모델 준비됨" else "⬇️ ${selectedModel()} 모델을 아직 받지 않았습니다") +
            (if (overlayOk) "" else "\n⚠️ 다른 앱 위에 표시 권한이 아직 꺼져 있습니다 (②)") + aiLine
    }

    private fun show(s: CaptureState.Snapshot) {
        level.progress = (s.levelDb + 60).coerceIn(0.0, 60.0).toInt()
        status.text = buildString {
            appendLine("상태: " + if (s.running) "같이 보기 중" else "대기")
            appendLine("경과 ${s.seconds}초 · 소리 ${s.soundSeconds}초 · " + String.format(Locale.US, "%.0f dB", s.levelDb))
            appendLine(s.modelStatus)
            if (s.chunks > 0) appendLine(
                String.format(Locale.US, "덩어리 %d개 · 언어 %s · 처리 %.1f초/%.1f초 · 버림 %d", s.chunks, s.lang, s.lastProcMs / 1000.0, s.lastChunkMs / 1000.0, s.dropped),
            )
            appendLine(s.message)
            if (s.sessionTokens > 0) appendLine(String.format(Locale.US, "Claude 사용: %,d 토큰 · 약 $%.3f · 챕터 %d개", s.sessionTokens, s.sessionUsd, s.chapters))
            s.noteSavedTo?.let { appendLine("노트: $it") }
            if (s.transcript.isNotEmpty()) {
                appendLine()
                append(s.transcript.takeLast(400))
            }
        }
    }

    private fun refreshKeyStatus() {
        fun line(k: String?) = if (k.isNullOrBlank()) "🔑 키가 아직 없습니다." else "🔑 키 저장됨 (…${k.takeLast(4)}). 폰 안에 암호화해 보관합니다."
        if (::keyStatus.isInitialized) keyStatus.text = line(Secrets.apiKey(this))
        if (::geminiStatus.isInitialized) geminiStatus.text = line(Secrets.key(this, "gemini"))
    }

    private fun userType() = prefs.getString(
        "userType",
        if (prefs.getString("provider", "claude") == "gemini") "gemini" else "claude",
    )!!

    /** 사용자 종류 + 섞어 쓰기 설정 → 실제로 부를 AI(provider) */
    private fun applyProvider() {
        val provider = when {
            userType() == "gemini" -> "gemini"
            prefs.getBoolean("mixGemini", false) -> "mix"
            else -> "claude"
        }
        prefs.edit().putString("provider", provider).apply()
        refreshModelInfo()
    }

    private fun showPanels(claude: LinearLayout, gemini: LinearLayout) {
        val t = userType()
        val mix = t == "claude" && prefs.getBoolean("mixGemini", false)
        claude.visibility = if (t == "claude") android.view.View.VISIBLE else android.view.View.GONE
        gemini.visibility = if (t == "gemini" || mix) android.view.View.VISIBLE else android.view.View.GONE
        mixBox?.visibility = if (t == "claude") android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun testGemini() {
        val k = Secrets.key(this, "gemini")
        if (k.isNullOrBlank()) { geminiStatus.text = "먼저 Gemini 키를 저장하세요."; return }
        geminiStatus.text = "연결 확인 중…"
        val models = listOf(
            prefs.getString("geminiLightModel", "gemini-3.1-flash-lite")!!,
            prefs.getString("geminiMainModel", "gemini-3.5-flash")!!,
        )
        Thread {
            val lines = models.map { model ->
                try {
                    val (t, u) = GeminiClient(k).stream(
                        model, "한 단어로만 답한다.",
                        org.json.JSONArray().put(ClaudeClient.text("연결 확인. '성공'이라고만 답해.")), 10,
                    )
                    runCatching { UsageLog.add(this, "연결테스트", model, u) }
                    "✅ $model: $t (${u.total}토큰, 무료)"
                } catch (e: Exception) {
                    "❌ $model: ${e.message}"
                }
            }
            runOnUiThread { geminiStatus.text = lines.joinToString("\n") }
        }.start()
    }

    private fun testConnection() {
        val k = Secrets.apiKey(this)
        if (k.isNullOrBlank()) { keyStatus.text = "먼저 키를 저장하세요."; return }
        keyStatus.text = "연결 확인 중…"
        val model = prefs.getString("haikuModel", "claude-haiku-5-5")!!
        Thread {
            val msg = try {
                val (t, u) = ClaudeClient(k).stream(
                    model, "한 단어로만 답한다.",
                    org.json.JSONArray().put(ClaudeClient.text("연결 확인. '성공'이라고만 답해.")), 10,
                )
                runCatching { UsageLog.add(this, "연결테스트", model, u) }
                "✅ Claude 연결 성공 ($model 응답: $t · ${u.total}토큰)"
            } catch (e: Exception) {
                "❌ ${e.message}"
            }
            runOnUiThread { keyStatus.text = msg }
        }.start()
    }

    private fun requestBasicPermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        requestPermissions(perms.toTypedArray(), REQ_PERMS)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val denied = permissions.filterIndexed { i, _ -> grantResults.getOrNull(i) != PackageManager.PERMISSION_GRANTED }
        CaptureState.update {
            it.copy(message = if (denied.isEmpty()) "권한 허용 완료." else "허용되지 않은 권한: " + denied.joinToString { p -> p.substringAfterLast('.') })
        }
    }

    private fun openBatterySettings() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            CaptureState.update { it.copy(message = "배터리 최적화가 이미 꺼져 있습니다.") }
            return
        }
        @Suppress("BatteryLife")
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        try { startActivity(intent) } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun downloadModel() {
        if (downloading) return
        val key = selectedModel()
        if (modelReady(key)) { modelInfo.text = "✅ $key 모델이 이미 있습니다"; return }
        val (name, size) = MODELS.getValue(key)
        val target = modelFile(key)
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        downloading = true
        Thread {
            try {
                val conn = URL(HF + name).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = true
                conn.connectTimeout = 15_000; conn.readTimeout = 30_000
                conn.inputStream.use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(1 shl 16)
                        var got = 0L; var lastPct = -1
                        while (true) {
                            val r = input.read(buf)
                            if (r < 0) break
                            out.write(buf, 0, r); got += r
                            val pct = (got * 100 / size).toInt()
                            if (pct != lastPct) {
                                lastPct = pct
                                runOnUiThread { modelInfo.text = "내려받는 중… $pct% (${got / 1_000_000}MB / ${size / 1_000_000}MB)" }
                            }
                        }
                    }
                }
                check(part.length() == size) { "크기가 맞지 않습니다 (${part.length()})" }
                part.renameTo(target)
                downloading = false
                runOnUiThread { refreshModelInfo() }
            } catch (e: Exception) {
                part.delete()
                downloading = false
                runOnUiThread { modelInfo.text = "내려받기 실패: ${e.message}. 다시 눌러 주세요." }
            }
        }.start()
    }

    private fun startFlow() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            CaptureState.update { it.copy(message = "먼저 ① 권한 허용을 눌러 주세요.") }; return
        }
        if (!modelReady()) {
            CaptureState.update { it.copy(message = "먼저 ④로 ${selectedModel()} 모델을 내려받아 주세요.") }; return
        }
        if (!Settings.canDrawOverlays(this)) {
            CaptureState.update { it.copy(message = "② 다른 앱 위에 표시를 허용해야 AI 동그라미가 뜹니다.") }; return
        }
        if (ytOnly.isChecked && !isYouTubeInstalled()) {
            CaptureState.update { it.copy(message = "YouTube 앱을 찾지 못했습니다. 'YouTube 소리만 듣기'를 끄고 시도하세요.") }; return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val intent = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_PROJECTION)
    }

    @Deprecated("Activity result API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PROJECTION) return
        if (resultCode != RESULT_OK || data == null) {
            CaptureState.update { it.copy(message = "캡처 동의가 취소되었습니다.") }; return
        }
        startForegroundService(
            Intent(this, CaptureService::class.java)
                .setAction(CaptureService.ACTION_START)
                .putExtra(CaptureService.EXTRA_CODE, resultCode)
                .putExtra(CaptureService.EXTRA_DATA, data)
                .putExtra(CaptureService.EXTRA_YT_ONLY, ytOnly.isChecked)
                .putExtra(CaptureService.EXTRA_MODEL, modelFile().path)
                .putExtra(CaptureService.EXTRA_LANG, prefs.getString("lang", "auto"))
                .putExtra(CaptureService.EXTRA_FAST, fast.isChecked),
        )
        openYouTube()
    }

    private fun isYouTubeInstalled() = try {
        packageManager.getApplicationInfo(CaptureService.YOUTUBE_PACKAGE, 0); true
    } catch (_: PackageManager.NameNotFoundException) { false }

    private fun openYouTube() {
        val launch = packageManager.getLaunchIntentForPackage(CaptureService.YOUTUBE_PACKAGE)
        if (launch != null) startActivity(launch)
    }
}
