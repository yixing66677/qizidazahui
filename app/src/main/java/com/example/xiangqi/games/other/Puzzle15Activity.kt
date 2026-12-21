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

/** 数字华容道 / N 数码：支持 3×3～8×8 滑块，小盘面用 IDA* / 加权 A* 求解，大盘面用启发式提示与帮走。 */
class Puzzle15Activity : AppCompatActivity() {
    companion object {
        fun start(c: Context) = c.startActivity(Intent(c, Puzzle15Activity::class.java))
        private val SIZES = (3..8).toList()
        private val SIZE_LABELS = listOf(
            "3×3（8 数码）", "4×4（15 数码）", "5×5（24 数码）",
            "6×6（35 数码）", "7×7（48 数码）", "8×8（63 数码）"
        )
    }

    private var size = 4
    private var difficulty = 1
    private var board = IntArray(16)
    private var steps = 0
    private var over = false
    private var hintTile = -1
    private var busy = false
    private var gen = 0
    private val history = ArrayList<Int>()
    private lateinit var view: Puzzle15View
    private lateinit var tvTitle: TextView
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
        tvTitle = findViewById(R.id.tvTitle)
        loadSettings()
        tvStatus = findViewById(R.id.tvStatus)
        view = Puzzle15View(this)
        val host = findViewById<FrameLayout>(R.id.boardHost)
        val holder = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL }
        holder.addView(view, android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        val undoBtn = nicheSmallButton(this, "撤销一步", 15f) { undo() }
        holder.addView(undoBtn, nicheButtonParams(1f, 3))
        host.addView(holder)
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfig() }
        findViewById<TextView>(R.id.btnSettings).apply {
            visibility = View.VISIBLE
            text = "设置"
            setOnClickListener { showConfig() }
        }
        findViewById<TextView>(R.id.btnExtra).apply {
            visibility = View.VISIBLE
            text = "帮走"
            setOnClickListener { computerMove() }
        }
        bindUndoButton { undo() }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        if (!restoreState()) reset()
    }

    private fun loadSettings() {
        val p = getSharedPreferences("puzzle15_settings", MODE_PRIVATE)
        size = p.getInt("size", 4).let { if (it in SIZES) it else 4 }
        difficulty = p.getInt("difficulty", 1).coerceIn(0, 2)
    }

    private fun saveSettings() {
        getSharedPreferences("puzzle15_settings", MODE_PRIVATE).edit()
            .putInt("size", size).putInt("difficulty", difficulty).apply()
    }

    private fun bestSteps(): Int = getSharedPreferences("puzzle15_records", MODE_PRIVATE).getInt("best_$size", 0)

    private fun recordBest() {
        val p = getSharedPreferences("puzzle15_records", MODE_PRIVATE)
        val old = p.getInt("best_$size", 0)
        if (old == 0 || steps < old) p.edit().putInt("best_$size", steps).apply()
    }

    private fun shuffleSteps(): Int = when (difficulty) {
        0 -> when (size) {
            3 -> 10
            4 -> 14
            else -> size * size
        }
        2 -> when (size) {
            3 -> 26
            4 -> 46
            else -> size * size * 4
        }
        else -> when (size) {
            3 -> 18
            4 -> 26
            else -> size * size * 2
        }
    }

    private fun showConfig() {
        if (busy || dialogs.isOpen) return
        val rows = listOf(
            OptionRow(
                label = "棋盘大小",
                isPopup = true,
                popupValue = size,
                popupLabels = SIZE_LABELS,
                popupValues = SIZES
            ),
            OptionRow("打乱难度", listOf("轻松", "标准", "困难"), difficulty)
        )
        dialogs.showOptionPanel("数字华容道 · 新局设置", rows) { sel ->
            size = sel[0].popupValue.takeIf { it in SIZES } ?: 4
            difficulty = sel[1].index.coerceIn(0, 2)
            saveSettings()
            reset()
        }
    }

    private fun reset() {
        gen++
        busy = false
        board = Puzzle15Logic.shuffle(size, shuffleSteps())
        steps = 0
        over = false
        hintTile = -1
        history.clear()
        update()
    }

    private fun persist() {
        if (!::view.isInitialized) return
        val base = listOf(size, difficulty, steps, if (over) 1 else 0, board.joinToString(","))
        val h = if (history.isEmpty()) "-" else history.joinToString(",")
        GameStore.put(this, "puzzle15_state", (base + h).joinToString("|"))
    }

    private fun restoreState(): Boolean {
        val p = GameStore.get(this, "puzzle15_state")?.split("|", limit = 6) ?: return false
        if (p.size < 5) return false
        val s = p[0].toIntOrNull() ?: return false
        if (s !in SIZES) return false
        val d = p[1].toIntOrNull() ?: return false
        val st = p[2].toIntOrNull() ?: return false
        val b = p[4].split(",").map { it.toIntOrNull() ?: return false }
        if (b.size != s * s || b.sorted() != (0 until s * s).toList()) return false
        size = s; difficulty = d.coerceIn(0, 2); steps = st.coerceAtLeast(0); over = p[3] == "1"
        board = b.toIntArray()
        // 撤销记录必须能从当前盘面一步步倒推回去，否则丢弃不加载
        history.clear()
        if (p.size >= 6 && p[5] != "-") {
            val hs = p[5].split(",").map { it.toIntOrNull() ?: return@map -1 }
            if (hs.size <= 500 && hs.all { it in 1 until s * s }) {
                val check = board.copyOf()
                var ok = true
                for (tile in hs.asReversed()) {
                    val tp = check.indexOf(tile); val bp = check.indexOf(0)
                    if (tp < 0 || bp < 0 || tp !in Puzzle15Logic.neighbors(bp, s)) { ok = false; break }
                    check[tp] = 0; check[bp] = tile
                }
                if (ok) history.addAll(hs)
            }
        }
        if (over != Puzzle15Logic.isSolved(board)) over = Puzzle15Logic.isSolved(board)
        hintTile = -1
        update()
        return true
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun update() {
        tvTitle.text = "数字华容道 · ${size * size - 1} 数码"
        view.setBoard(board, size, hintTile)
        tvStatus.text = when {
            over -> "完成！共 $steps 步" + (bestSteps().let { if (it > 0) " · 最佳 $it 步" else "" }) + " · 点「新局」再来一局"
            busy -> "电脑思考中…"
            hintTile >= 0 -> "提示：移动「${hintTile}」号牌（橙色高亮）"
            else -> {
                val best = bestSteps()
                "步数 $steps" + (if (best > 0) "（最佳 $best）" else "") + " · 点击空格旁的牌滑动或点「提示」「帮走」"
            }
        }
        persist()
    }

    private fun onTile(pos: Int) {
        if (over || busy) return
        val blank = board.indexOf(0)
        if (pos !in Puzzle15Logic.neighbors(blank, size)) return
        applyTile(board[pos])
    }

    private fun applyTile(tile: Int) {
        val pos = board.indexOf(tile)
        val blank = board.indexOf(0)
        if (pos < 0 || blank < 0 || pos !in Puzzle15Logic.neighbors(blank, size)) return
        board[blank] = tile
        board[pos] = 0
        steps++
        history.add(tile)
        if (history.size > 500) history.removeAt(0)
        hintTile = -1
        if (Puzzle15Logic.isSolved(board)) { over = true; recordBest() }
        update()
    }

    private fun undo() {
        if (busy) return
        if (over) { Toast.makeText(this, "本局已完成，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (history.isEmpty()) { Toast.makeText(this, "没有可撤销的步数", Toast.LENGTH_SHORT).show(); return }
        val tile = history.removeAt(history.size - 1)
        val tp = board.indexOf(tile); val bp = board.indexOf(0)
        if (tp >= 0 && bp >= 0 && tp in Puzzle15Logic.neighbors(bp, size)) {
            board[tp] = 0; board[bp] = tile
        }
        steps = (steps - 1).coerceAtLeast(0)
        hintTile = -1
        update()
    }

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已完成，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (busy) { Toast.makeText(this, "电脑正在计算，请稍候", Toast.LENGTH_SHORT).show(); return }
        busy = true
        val myGen = ++gen
        val snap = board.copyOf()
        val n = size
        val avoid = history.lastOrNull() ?: -1
        update()
        lifecycleScope.launch {
            val tile = withContext(Dispatchers.Default) { Puzzle15Ai.nextMove(snap, n, 900L, avoid) }
            if (myGen != gen) return@launch
            busy = false
            hintTile = tile
            if (tile < 0) Toast.makeText(this@Puzzle15Activity, "没有可移动的牌", Toast.LENGTH_SHORT).show()
            update()
        }
    }

    private fun computerMove() {
        if (over) { Toast.makeText(this, "本局已完成，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (busy) { Toast.makeText(this, "电脑正在计算，请稍候", Toast.LENGTH_SHORT).show(); return }
        busy = true
        val myGen = ++gen
        val snap = board.copyOf()
        val n = size
        val avoid = history.lastOrNull() ?: -1
        update()
        lifecycleScope.launch {
            val tile = withContext(Dispatchers.Default) { Puzzle15Ai.nextMove(snap, n, 900L, avoid) }
            if (myGen != gen) return@launch
            busy = false
            if (tile >= 0) {
                hintTile = tile
                applyTile(tile)
            } else update()
        }
    }

    private inner class Puzzle15View(c: Context) : View(c) {
        private var b = IntArray(16)
        private var n = 4
        private var hint = -1
        private var ox = 0f; private var oy = 0f; private var cell = 0f
        private val tilePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#FF9800")
        }
        private val rect = RectF()

        fun setBoard(board: IntArray, size: Int, hintTile: Int) {
            b = board.copyOf(); n = size; hint = hintTile; invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val side = minOf(width, height).toFloat() * 0.94f
            cell = side / n
            ox = (width - side) / 2f
            oy = (height - side) / 2f
            canvas.drawRoundRect(RectF(ox - cell * 0.08f, oy - cell * 0.08f, ox + side + cell * 0.08f, oy + side + cell * 0.08f),
                cell * 0.12f, cell * 0.12f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#5D4037") })
            for (i in 0 until n * n) {
                val r = i / n; val c = i % n
                rect.set(ox + c * cell + cell * 0.04f, oy + r * cell + cell * 0.04f,
                    ox + (c + 1) * cell - cell * 0.04f, oy + (r + 1) * cell - cell * 0.04f)
                val v = b.getOrElse(i) { 0 }
                if (v == 0) {
                    tilePaint.style = Paint.Style.FILL
                    tilePaint.color = Color.parseColor("#3E2723")
                    canvas.drawRoundRect(rect, cell * 0.1f, cell * 0.1f, tilePaint)
                    continue
                }
                tilePaint.style = Paint.Style.FILL
                tilePaint.color = if (v == hint) Color.parseColor("#FFE0A3") else Color.parseColor("#F7E7C6")
                canvas.drawRoundRect(rect, cell * 0.1f, cell * 0.1f, tilePaint)
                tilePaint.color = Color.parseColor("#B08A5A")
                tilePaint.style = Paint.Style.STROKE
                tilePaint.strokeWidth = cell * 0.025f
                canvas.drawRoundRect(rect, cell * 0.1f, cell * 0.1f, tilePaint)
                if (v == hint) {
                    hintPaint.strokeWidth = cell * 0.055f
                    canvas.drawRoundRect(rect, cell * 0.1f, cell * 0.1f, hintPaint)
                }
                textPaint.color = Color.parseColor("#3E2723")
                textPaint.textSize = cell * when {
                    v >= 100 -> 0.32f
                    v >= 10 -> 0.42f
                    else -> 0.48f
                }
                val ty = rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(v.toString(), rect.centerX(), ty, textPaint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN && cell > 0f) {
                val c = ((event.x - ox) / cell).toInt()
                val r = ((event.y - oy) / cell).toInt()
                if (c in 0 until n && r in 0 until n) onTile(r * n + c)
            }
            return true
        }
    }
}