package com.example.xiangqi.games.other

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.OptionRow
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.i18n.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** 猜数字 / Mastermind：4 格彩钉，内置 Knuth 极小化最大候选集的猜解器负责提示。 */
class MastermindActivity : AppCompatActivity() {
    companion object {
        fun start(c: Context) = c.startActivity(Intent(c, MastermindActivity::class.java))
    }

    private val pegColors = intArrayOf(
        Color.parseColor("#D32F2F"), Color.parseColor("#1976D2"), Color.parseColor("#388E3C"),
        Color.parseColor("#F9A825"), Color.parseColor("#7B1FA2"), Color.parseColor("#EF6C00")
    )
    private var colors = 6
    private var slots = 4
    private var maxGuesses = 10
    private var secretCode = 0
    private var history = ArrayList<Pair<Int, Int>>()
    private var guess = IntArray(4) { -1 }
    private var selectedColor = 0
    private var over = false
    private var won = false
    private var busy = false
    private var gen = 0
    private val undo = SnapshotUndo()
    private lateinit var view: MastermindView
    private lateinit var palette: PaletteView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_other_play)
        applyOtherPlayInsets()
        dialogs = DialogManager(this, findViewById(R.id.overlayContainer))
        findViewById<FrameLayout>(R.id.overlayContainer).apply {
            isClickable = true
            setOnClickListener { dialogs.back() }
        }
        findViewById<TextView>(R.id.tvTitle).text = "猜数字 · Mastermind"
        tvStatus = findViewById(R.id.tvStatus)
        val host = findViewById<FrameLayout>(R.id.boardHost)
        val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        view = MastermindView(this)
        holder.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        palette = PaletteView(this)
        holder.addView(palette, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, nicheDp(54)))
        val inputRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        inputRow.addView(nicheSmallButton(this, "清空当前行", 16f) { clearGuess() }, nicheButtonParams(1f, 3))
        inputRow.addView(nicheSmallButton(this, "提交猜测", 16f) { submitGuess() }, nicheButtonParams(1f, 3))
        holder.addView(inputRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        host.addView(holder)

        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfig() }
        findViewById<TextView>(R.id.btnSettings).apply {
            visibility = View.VISIBLE
            setOnClickListener { showConfig() }
        }
        bindUndoButton { onUndo() }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        if (!restoreState()) reset()
    }

    private fun showConfig() {
        if (busy || dialogs.isOpen) return
        val rows = listOf(
            OptionRow("颜色数量", listOf("4 色（简单）", "5 色（中等）", "6 色（标准）"), (colors - 4).coerceIn(0, 2)),
            OptionRow("每行格数", listOf("4 格", "3 格"), if (slots == 4) 0 else 1)
        )
        dialogs.showOptionPanel("猜数字 · 新局设置", rows) { sel ->
            colors = sel[0].index + 4
            slots = if (sel[1].index == 0) 4 else 3
            reset()
        }
    }

    private fun totalCodes(): Int {
        var n = 1
        repeat(slots) { n *= colors }
        return n
    }

    private fun reset() {
        gen++
        busy = false
        undo.clear()
        val total = totalCodes()
        secretCode = Random.nextInt(total)
        history = ArrayList()
        guess = IntArray(slots) { -1 }
        selectedColor = 0
        over = false; won = false
        update()
    }

    private fun exportSnapshot(): String {
        val hist = history.joinToString(";") { "${it.first}:${it.second}" }
        val g = guess.joinToString(",")
        return listOf(colors, slots, secretCode, if (over) 1 else 0, if (won) 1 else 0, hist, g).joinToString("|")
    }

    private fun persist() {
        if (!::view.isInitialized) return
        GameStore.put(this, "mastermind_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "mastermind_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 7)
        if (p.size < 7) return false
        val c = p[0].toIntOrNull() ?: return false
        val s = p[1].toIntOrNull() ?: return false
        if (c !in 4..6 || s !in 3..4) return false
        val sc = p[2].toIntOrNull() ?: return false
        colors = c; slots = s
        if (sc !in 0 until totalCodes()) return false
        secretCode = sc; over = p[3] == "1"; won = p[4] == "1"
        val g = p[6].split(",").map { it.toIntOrNull() ?: return false }
        if (g.size != slots || g.any { it < -1 || it >= colors }) return false
        guess = g.toIntArray()
        val h = ArrayList<Pair<Int, Int>>()
        if (p[5].isNotBlank()) {
            val answer = MastermindRules.decode(secretCode, colors, slots)
            for (part in p[5].split(";")) {
                val kv = part.split(":")
                if (kv.size != 2) return false
                val code = kv[0].toIntOrNull() ?: return false
                if (code !in 0 until totalCodes()) return false
                if (h.size >= maxGuesses) return false
                // 反馈按秘密答案重新计算，防止存档里的棋盘/反馈被改坏
                val fb = MastermindRules.feedback(answer, MastermindRules.decode(code, colors, slots))
                h.add(code to fb)
            }
        }
        val lastWon = h.lastOrNull()?.let { MastermindRules.black(it.second) == slots } == true
        over = p[3] == "1"; won = p[4] == "1"
        if (won && !lastWon) return false
        if (over && !won && h.size < maxGuesses) return false
        if (lastWon) { over = true; won = true }
        gen++
        busy = false
        history = h; selectedColor = 0
        update()
        return true
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun clearGuess() {
        if (over) return
        guess = IntArray(slots) { -1 }
        update()
    }

    private fun submitGuess() {
        if (over || busy) return
        if (guess.any { it < 0 }) { Toast.makeText(this, "先把 ${slots} 格填满再提交", Toast.LENGTH_SHORT).show(); return }
        val guessCode = MastermindRules.encode(guess, colors)
        undo.record(exportSnapshot())
        val fb = MastermindRules.feedback(MastermindRules.decode(secretCode, colors, slots), guess)
        history.add(guessCode to fb)
        val b = MastermindRules.black(fb)
        if (b == slots) {
            over = true; won = true
        } else if (history.size >= maxGuesses) {
            over = true; won = false
        } else {
            guess = IntArray(slots) { -1 }
        }
        update()
    }

    private fun answerText(code: Int = secretCode, c: Int = colors, s: Int = slots): String =
        MastermindRules.decode(code, c, s).joinToString(" ") { (it + 1).toString() }

    private fun fillGuess(code: Int) {
        guess = MastermindRules.decode(code, colors, slots)
    }

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (busy) { Toast.makeText(this, "电脑正在计算，请稍候", Toast.LENGTH_SHORT).show(); return }
        busy = true
        val myGen = ++gen
        val snapHist = history.toList()
        val c = colors; val s = slots
        update()
        lifecycleScope.launch {
            val best = withContext(Dispatchers.Default) {
                MastermindSolver(s, c).bestGuess(snapHist, 2)
            }
            if (myGen != gen) return@launch
            busy = false
            fillGuess(best)
            // 只给试探建议，不提前泄露这一猜的真实反馈（否则等于开卷）
            tvStatus.text = "提示：试试 ${answerText(best, c, s)}（已填入猜测区，点「提交猜测」看真实反馈）"
            // 关键：把填入的猜测同步给画板，否则界面上看不到提示填好的颜色
            view.setData(history.toList(), guess, slots, over)
            palette.invalidate()
            persist()
        }
    }

    private fun onUndo() {
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        gen++
        busy = false
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun update() {
        view.setData(history.toList(), guess, slots, over)
        palette.setColors(colors, selectedColor)
        palette.invalidate()
        val last = history.lastOrNull()
        tvStatus.text = when {
            busy -> "电脑正在计算最佳猜测…"
            over && won -> "猜中了！用了 ${history.size} 次 · 点「新局」再来一局"
            over && !won -> "$maxGuesses 次机会用完，答案是 ${answerText()} · 点「新局」再来一局"
            last != null -> "已猜 ${history.size}/$maxGuesses 次 · 上次 ${MastermindRules.black(last.second)} 黑 ${MastermindRules.white(last.second)} 白"
            else -> "点下方色块填格，再点「提交猜测」；「提示」会给最优试探"
        }
        persist()
    }

    private inner class PaletteView(c: Context) : View(c) {
        private var count = 6
        private var selected = 0
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        fun setColors(c: Int, sel: Int) { count = c; selected = sel }
        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val gap = w / count
            for (i in 0 until count) {
                val cx = gap * (i + 0.5f); val cy = h / 2f
                val r = minOf(gap * 0.33f, h * 0.32f)
                p.style = Paint.Style.FILL; p.color = pegColors[i]
                canvas.drawCircle(cx, cy, r, p)
                if (i == selected) {
                    ring.color = Color.WHITE; ring.strokeWidth = nichedp(3f)
                    canvas.drawCircle(cx, cy, r + nichedp(2f), ring)
                    ring.color = Color.parseColor("#FFC107"); ring.strokeWidth = nichedp(2f)
                    canvas.drawCircle(cx, cy, r + nichedp(5f), ring)
                }
            }
        }
        private fun nichedp(v: Float) = v * resources.displayMetrics.density
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN && !over && !busy) {
                val idx = (event.x / (width.toFloat() / count)).toInt().coerceIn(0, count - 1)
                selectedColor = idx
                val slot = guess.indexOfFirst { it < 0 }
                if (slot >= 0) guess[slot] = idx
                update()
            }
            return true
        }
    }

    private inner class MastermindView(c: Context) : View(c) {
        private var hist: List<Pair<Int, Int>> = emptyList()
        private var cur = IntArray(4) { -1 }
        private var nSlots = 4
        private var finished = false
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        private var slotRects = ArrayList<RectF>()

        fun setData(history: List<Pair<Int, Int>>, guess: IntArray, slots: Int, over: Boolean) {
            hist = history; cur = guess.copyOf(); nSlots = slots; finished = over; invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val rows = maxGuesses
            val rowH = h / rows
            val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2F4A37") }
            canvas.drawRoundRect(RectF(0f, 0f, w, h), nichedp(8f), nichedp(8f), bg)
            slotRects = ArrayList()
            val pegW = minOf(w * 0.58f, rowH * 3.0f)
            val left = w * 0.10f
            for (r in 0 until rows) {
                val cy = rowH * (r + 0.5f)
                val showCur = r == hist.size && !finished
                val showHist = r < hist.size
                // 行号
                p.style = Paint.Style.FILL; p.color = Color.parseColor("#B0BEC5")
                txt.textSize = minOf(rowH * 0.32f, nichedp(13f))
                val base = cy - (txt.descent() + txt.ascent()) / 2f
                canvas.drawText((r + 1).toString(), left * 0.45f, base, txt)
                val gap = pegW / maxOf(nSlots, 1)
                val rad = minOf(gap * 0.30f, rowH * 0.34f)
                val values: IntArray? = when {
                    showHist -> MastermindRules.decode(hist[r].first, colors, nSlots)
                    showCur -> cur
                    else -> null
                }
                for (i in 0 until nSlots) {
                    val cx = left + gap * (i + 0.5f)
                    val rect = RectF(cx - gap * 0.42f, cy - rowH * 0.40f, cx + gap * 0.42f, cy + rowH * 0.40f)
                    if (showCur) slotRects.add(rect)
                    p.style = Paint.Style.FILL
                    p.color = if (showCur) Color.parseColor("#4E6B55") else Color.parseColor("#233A2A")
                    canvas.drawRoundRect(rect, rad, rad, p)
                    if (values != null && values[i] >= 0) {
                        p.color = pegColors[values[i].coerceIn(0, colors - 1)]
                        canvas.drawCircle(cx, cy, rad, p)
                        if (showCur) {
                            ring.color = Color.WHITE; ring.strokeWidth = nichedp(1.5f)
                            canvas.drawCircle(cx, cy, rad, ring)
                        }
                    } else if (showCur) {
                        ring.color = Color.parseColor("#90A4AE"); ring.strokeWidth = nichedp(1.2f)
                        canvas.drawCircle(cx, cy, rad * 0.72f, ring)
                    }
                }
                if (showHist) {
                    val fb = hist[r].second
                    val b = MastermindRules.black(fb); val white = MastermindRules.white(fb)
                    p.style = Paint.Style.FILL; p.color = Color.parseColor("#ECEFF1")
                    txt.textSize = minOf(rowH * 0.30f, nichedp(13f))
                    val fy = cy - (txt.descent() + txt.ascent()) / 2f
                    canvas.drawText(if (com.example.xiangqi.i18n.I18n.isEnglish(context)) "${b}B ${white}W" else "${b}黑${white}白", left + pegW + (w - left - pegW) * 0.45f, fy, txt)
                }
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN && !over && !busy) {
                for (i in slotRects.indices) {
                    if (slotRects[i].contains(event.x, event.y)) {
                        if (i < guess.size) { guess[i] = if (guess[i] >= 0) -1 else selectedColor }
                        update()
                        return true
                    }
                }
            }
            return true
        }
        private fun nichedp(v: Float) = v * resources.displayMetrics.density
    }
}