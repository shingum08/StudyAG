package com.studybuddy.probe

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs

/**
 * 다른 앱 위에 떠 있는 AI 동그라미와, 누르면 열리는 패널.
 * 패널: [자막 | 해설] 보기 전환, 🧒 초보자 해설 · 번역 · 압축 노트 버튼,
 *      화면도 같이 보기 · 최신 정보 확인 옵션, 위/아래 이동 · 닫기 · 중지.
 */
class OverlayController(
    private val ctx: Context,
    private val onStopRequested: () -> Unit,
    private val onExplain: (withScreen: Boolean, webSearch: Boolean) -> Unit,
    private val onTranslate: () -> Unit,
    private val onNote: () -> Unit,
) {
    private enum class Mode { TRANSCRIPT, CARD }

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val prefs = ctx.getSharedPreferences("probe", Context.MODE_PRIVATE)
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()

    private val bubble = TextView(ctx)
    private val bubbleBg = GradientDrawable()
    private val bubbleParams = WindowManager.LayoutParams(
        dp(54), dp(54),
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = ctx.resources.displayMetrics.widthPixels - dp(66)
        y = dp(220)
    }

    private val panelRoot = FrameLayout(ctx)
    private val header = TextView(ctx)
    private val content = TextView(ctx)
    private val scroll = ScrollView(ctx)
    private val footer = TextView(ctx)
    private lateinit var tabTranscript: TextView
    private lateinit var tabCard: TextView
    private lateinit var optScreen: TextView
    private lateinit var optWeb: TextView
    private val panelParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = if (prefs.getBoolean("panelTop", false)) Gravity.TOP else Gravity.BOTTOM
        y = dp(16)
    }

    private var bubbleShown = false
    private var panelShown = false
    private var mode = Mode.TRANSCRIPT
    private var withScreen = prefs.getBoolean("withScreen", false)
    private var webSearch = prefs.getBoolean("webSearch", false)
    private var last: CaptureState.Snapshot? = null

    init {
        buildBubble()
        buildPanel()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildBubble() {
        bubbleBg.shape = GradientDrawable.OVAL
        bubbleBg.setColor(Color.parseColor("#3D5AFE"))
        bubbleBg.setStroke(dp(2), Color.WHITE)
        bubble.background = bubbleBg
        bubble.text = "AI"
        bubble.gravity = Gravity.CENTER
        bubble.setTextColor(Color.WHITE)
        bubble.textSize = 15f
        bubble.setTypeface(bubble.typeface, Typeface.BOLD)
        bubble.alpha = 0.6f

        val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragging = false
        bubble.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = bubbleParams.x; startY = bubbleParams.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX; val dy = e.rawY - downY
                    if (!dragging && (abs(dx) > slop || abs(dy) > slop)) dragging = true
                    if (dragging) {
                        bubbleParams.x = startX + dx.toInt()
                        bubbleParams.y = startY + dy.toInt()
                        if (bubbleShown) wm.updateViewLayout(bubble, bubbleParams)
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) togglePanel()
                    true
                }
                else -> false
            }
        }
    }

    private fun chip(label: String, primary: Boolean = false, onClick: () -> Unit): TextView = TextView(ctx).apply {
        text = label
        gravity = Gravity.CENTER
        textSize = if (primary) 15f else 13f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setTextColor(Color.WHITE)
        if (primary) setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(8), dp(if (primary) 11 else 8), dp(8), dp(if (primary) 11 else 8))
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(Color.parseColor(if (primary) "#3D5AFE" else "#33FFFFFF"))
        }
        setOnClickListener { onClick() }
    }

    private fun row(vararg views: Pair<View, Float>): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(4), 0, dp(4))
        views.forEach { (v, w) ->
            addView(
                v,
                if (w > 0) LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, w).apply { setMargins(dp(3), 0, dp(3), 0) }
                else LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(3), 0, dp(3), 0) },
            )
        }
    }

    private fun buildPanel() {
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#EB202124"))
            }
        }

        header.setTextColor(Color.parseColor("#B0FFFFFF"))
        header.textSize = 11.5f
        header.maxLines = 2

        tabTranscript = chip("자막") { mode = Mode.TRANSCRIPT; refresh(scrollToEnd = true) }
        tabCard = chip("해설 결과") { mode = Mode.CARD; refresh(scrollToTop = true) }
        card.addView(row(header to 1f, tabTranscript to 0f, tabCard to 0f))

        content.setTextColor(Color.WHITE)
        content.textSize = 14.5f
        content.setLineSpacing(0f, 1.2f)
        content.setPadding(0, dp(6), 0, dp(6))
        content.setTextIsSelectable(false)
        scroll.addView(content)
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(190)))

        val explain = chip("🧒 초보자 해설", primary = true) {
            mode = Mode.CARD
            onExplain(withScreen, webSearch)
            refresh(scrollToTop = true)
        }
        val translate = chip("번역") { mode = Mode.CARD; onTranslate(); refresh(scrollToTop = true) }
        val note = chip("압축 노트") { mode = Mode.CARD; onNote(); refresh(scrollToTop = true) }
        card.addView(row(explain to 2f, translate to 1f, note to 1.3f))

        optScreen = chip("") {
            withScreen = !withScreen
            prefs.edit().putBoolean("withScreen", withScreen).apply()
            refreshOptions()
        }
        optWeb = chip("") {
            webSearch = !webSearch
            prefs.edit().putBoolean("webSearch", webSearch).apply()
            refreshOptions()
        }
        card.addView(row(optScreen to 1f, optWeb to 1f))
        refreshOptions()

        footer.setTextColor(Color.parseColor("#80FFFFFF"))
        footer.textSize = 11f
        footer.maxLines = 2
        val move = chip("위↕아래") {
            val top = panelParams.gravity == Gravity.TOP
            panelParams.gravity = if (top) Gravity.BOTTOM else Gravity.TOP
            prefs.edit().putBoolean("panelTop", !top).apply()
            if (panelShown) wm.updateViewLayout(panelRoot, panelParams)
        }
        val close = chip("닫기") { togglePanel() }
        val stop = chip("중지") { onStopRequested() }
        card.addView(row(footer to 1f, move to 0f, close to 0f, stop to 0f))

        panelRoot.setPadding(dp(8), 0, dp(8), 0)
        panelRoot.addView(card)
    }

    private fun refreshOptions() {
        optScreen.text = (if (withScreen) "☑" else "☐") + " 화면도 같이 보기"
        optWeb.text = (if (webSearch) "☑" else "☐") + " 최신 정보 확인"
        optScreen.alpha = if (withScreen) 1f else 0.6f
        optWeb.alpha = if (webSearch) 1f else 0.6f
    }

    fun show() {
        if (!bubbleShown) {
            wm.addView(bubble, bubbleParams)
            bubbleShown = true
        }
    }

    /** 화면 캡처 직전에 위젯을 숨긴다 (캡처에 위젯이 찍히지 않도록). */
    fun setHidden(hidden: Boolean) {
        val v = if (hidden) View.INVISIBLE else View.VISIBLE
        bubble.visibility = v
        panelRoot.visibility = v
    }

    private fun togglePanel() {
        if (panelShown) {
            wm.removeView(panelRoot)
            panelShown = false
            bubble.alpha = 0.6f
        } else {
            wm.addView(panelRoot, panelParams)
            panelShown = true
            bubble.alpha = 1f
            refresh(scrollToEnd = mode == Mode.TRANSCRIPT)
        }
    }

    fun render(s: CaptureState.Snapshot) {
        last = s
        bubbleBg.setStroke(
            dp(3),
            when {
                s.busy != null -> Color.parseColor("#FFD600")
                s.running && s.modelReady -> Color.parseColor("#00E676")
                s.running -> Color.parseColor("#FFD600")
                else -> Color.WHITE
            },
        )
        bubble.text = if (s.busy != null) "…" else "AI"
        refresh(scrollToEnd = mode == Mode.TRANSCRIPT && !scroll.canScrollVertically(1))
    }

    private fun refresh(scrollToEnd: Boolean = false, scrollToTop: Boolean = false) {
        val s = last ?: CaptureState.snapshot
        header.text = if (s.modelReady) {
            String.format("● 받아쓰는 중 · %s · 처리 %.1f초/%.1f초", s.lang, s.lastProcMs / 1000.0, s.lastChunkMs / 1000.0) +
                (if (s.chapters > 0) " · 챕터 ${s.chapters}" else "")
        } else {
            s.modelStatus
        }
        tabTranscript.alpha = if (mode == Mode.TRANSCRIPT) 1f else 0.5f
        tabCard.alpha = if (mode == Mode.CARD) 1f else 0.5f
        content.text = when (mode) {
            Mode.TRANSCRIPT -> s.transcript.ifEmpty { "아직 받아쓴 내용이 없습니다. YouTube에서 강의를 재생하세요. 첫 자막은 10초쯤 뒤에 나옵니다." }
            Mode.CARD -> buildString {
                if (s.cardTitle.isNotEmpty()) append("【${s.cardTitle}】\n")
                s.busy?.let { append("⏳ ").append(it).append("\n\n") }
                append(s.card.ifEmpty { if (s.busy == null) "🧒 초보자 해설을 누르면 방금 나온 내용을 쉽게 풀어 드려요." else "" })
                s.noteSavedTo?.let { if (s.cardTitle == "압축 노트" && s.busy == null) append("\n\n📁 저장: ").append(it) }
            }
        }
        footer.text = buildString {
            if (s.lastCallTokens.isNotEmpty()) append(s.lastCallTokens)
            if (s.sessionTokens > 0) append(String.format("\n이번 영상 %,d 토큰 · 약 $%.3f", s.sessionTokens, s.sessionUsd))
        }
        if (!panelShown) return
        if (scrollToTop) scroll.post { scroll.scrollTo(0, 0) }
        else if (scrollToEnd) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    fun hide() {
        if (panelShown) { runCatching { wm.removeView(panelRoot) }; panelShown = false }
        if (bubbleShown) { runCatching { wm.removeView(bubble) }; bubbleShown = false }
    }
}
