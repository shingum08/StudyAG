package com.studybuddy.probe

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 사용량 기록 화면: 오늘 · 이번 달 · 전체, 기능별, 최근 호출 목록 */
class UsageActivity : Activity() {

    private val prefs by lazy { getSharedPreferences("probe", MODE_PRIVATE) }
    private lateinit var body: TextView
    private lateinit var rateInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad * 2)
        }
        col.addView(TextView(this).apply {
            text = "📊 사용량 기록"; textSize = 22f; setTypeface(typeface, Typeface.BOLD)
        })
        col.addView(TextView(this).apply {
            text = "이 앱이 Claude를 부를 때마다 센 토큰입니다. 다른 작업과 섞이지 않습니다. 예상 비용은 공개 가격(2026년 12월 기준)으로 계산한 값이라 실제 청구와 조금 다를 수 있어요."
            textSize = 13f
            setPadding(0, pad / 2, 0, pad / 2)
        })

        val rateRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        rateRow.addView(TextView(this).apply { text = "환율 1달러 = "; textSize = 14f })
        rateInput = EditText(this).apply {
            setText(prefs.getInt("krwPerUsd", 1400).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 14f
            minEms = 4
        }
        rateRow.addView(rateInput)
        rateRow.addView(TextView(this).apply { text = "원"; textSize = 14f })
        rateRow.addView(Button(this).apply {
            text = "적용"; isAllCaps = false
            setOnClickListener {
                rateInput.text.toString().toIntOrNull()?.let { prefs.edit().putInt("krwPerUsd", it).apply() }
                refresh()
            }
        })
        col.addView(rateRow)

        body = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setPadding(0, pad / 2, 0, pad)
        }
        col.addView(body)

        col.addView(Button(this).apply {
            text = "새로고침"; isAllCaps = false
            setOnClickListener { refresh() }
        })
        col.addView(Button(this).apply {
            text = "기록 지우기"; isAllCaps = false
            setOnClickListener {
                AlertDialog.Builder(this@UsageActivity)
                    .setMessage("사용량 기록을 모두 지울까요? 되돌릴 수 없어요. (Claude 계정의 실제 사용량과 잔액은 바뀌지 않습니다.)")
                    .setPositiveButton("지우기") { _, _ -> UsageLog.clear(this@UsageActivity); refresh() }
                    .setNegativeButton("취소", null)
                    .show()
            }
        })

        setContentView(ScrollView(this).apply { addView(col) })
        refresh()
    }

    private fun refresh() {
        val all = UsageLog.load(this)
        val rate = prefs.getInt("krwPerUsd", 1400)
        val now = Calendar.getInstance()
        val dayStart = (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val monthStart = (now.clone() as Calendar).apply {
            set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        fun money(usd: Double) = String.format(Locale.US, "$%.3f (약 %,d원)", usd, Math.round(usd * rate))
        fun summary(label: String, list: List<UsageLog.Entry>): String {
            val usd = list.sumOf { it.cost ?: 0.0 }
            val unknown = list.count { it.cost == null }
            return String.format(
                Locale.US, "%s  %d회 · 입력 %,d · 출력 %,d 토큰\n      %s%s",
                label, list.size,
                list.sumOf { it.input + it.cacheRead + it.cacheWrite }, list.sumOf { it.output },
                money(usd), if (unknown > 0) " · 가격 모름 ${unknown}회" else "",
            )
        }

        val month = all.filter { it.time >= monthStart }
        body.text = buildString {
            if (all.isEmpty()) {
                append("아직 기록이 없습니다. 같이 보기에서 🧒 초보자 해설을 눌러 보세요.")
                return@buildString
            }
            appendLine(summary("오늘    ", all.filter { it.time >= dayStart }))
            appendLine(summary("이번 달 ", month))
            appendLine(summary("전체    ", all))
            appendLine()
            appendLine("■ 이번 달 기능별")
            month.groupBy { it.feature }.toList().sortedByDescending { (_, l) -> l.sumOf { it.cost ?: 0.0 } }.forEach { (f, l) ->
                val usd = l.sumOf { it.cost ?: 0.0 }
                appendLine(String.format(Locale.US, "  %-6s %3d회 · 평균 %,d 토큰 · %s", f, l.size, l.sumOf { it.tokens } / l.size, money(usd)))
            }
            appendLine()
            appendLine("■ 최근 30회")
            val fmt = SimpleDateFormat("MM/dd HH:mm", Locale.KOREA)
            all.takeLast(30).reversed().forEach { e ->
                append(fmt.format(Date(e.time))).append("  ").append(e.feature).append('\n')
                append(String.format(Locale.US, "   입력 %,d", e.input + e.cacheRead + e.cacheWrite))
                if (e.cacheRead > 0) append(String.format(Locale.US, "(캐시 %,d)", e.cacheRead))
                append(String.format(Locale.US, " · 출력 %,d", e.output))
                if (e.searches > 0) append(" · 검색 ${e.searches}")
                append(" · ").append(e.cost?.let { String.format(Locale.US, "$%.4f", it) } ?: "가격 모름").append('\n')
            }
        }
    }
}
