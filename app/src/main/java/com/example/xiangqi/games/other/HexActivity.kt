package com.example.xiangqi.games.other

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.i18n.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 六角棋 Hex：9×9 菱形棋盘，红方左右连通、蓝方上下连通，内置 MCTS 本机 AI。 */
class HexActivity : AppCompatActivity() {
    companion object {
        fun start(c: Context) = c.startActivity(Intent(c, HexActivity::class.java))
    }

    private var board = IntArray(HexRules.CELLS)
    private var turn = 1
    private var over = false
    private var winner = 0
    private var hintCell = -1
    private var aiGen = 0
    private var hintGen = 0
    private lateinit var view: HexView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "hex"
    private val firstLabels = listOf("红方先走（左→右）", "蓝方先走（上→下）")

    private fun isHumanTurn(): Boolean = cfg.pvp || turn == 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_other_play)
        applyOtherPlayInsets()
        cfg = OtherPlayPanels.load(this, boardKey)
        dialogs = DialogManager(this, findViewById(R.id.overlayContainer))
        findViewById<FrameLayout>(R.id.overlayContainer).apply {
            isClickable = true
            setOnClickListener { dialogs.back() }
        }
        findViewById<TextView>(R.id.tvTitle).text = "六角棋 Hex"
        tvStatus = findViewById(R.id.tvStatus)
        view = HexView(this).also { it.flipped = cfg.flipped }
        findViewById<FrameLayout>(R.id.boardHost).addView(view)
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfig(true) }
        findViewById<TextView>(R.id.btnSettings).apply {
            visibility = View.VISIBLE
            setOnClickListener { showConfig(false) }
        }
        bindUndoButton { onUndo() }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        if (!restoreState()) reset()
    }

    private fun exportSnapshot(): String =
        board.joinToString(",") + "|" + turn + "|" + (if (over) 1 else 0) + "|" + winner

    private fun persist() {
        if (!::view.isInitialized) return
        GameStore.put(this, "hex_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "hex_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 4)
        if (p.size < 4) return false
        val b = p[0].split(",").map { it.toIntOrNull() ?: return false }
        if (b.size != HexRules.CELLS || b.any { it !in 0..2 }) return false
        val t = p[1].toIntOrNull() ?: return false
        if (t !in 1..2) return false
        aiGen++; hintGen++
        board = b.toIntArray(); turn = t; over = p[2] == "1"; winner = p[3].toIntOrNull() ?: 0
        hintCell = -1
        if (!over) { val w = HexRules.winner(board); if (w != 0) { over = true; winner = w } }
        update()
        if (!over && !cfg.pvp && turn == 2) aiTurn()
        return true
    }

    override fun onPause() {
        super.onPause(); persist()
    }

    private fun showConfig(resetAfter: Boolean) {
        if (dialogs.isOpen) return
        OtherPlayPanels.show(dialogs, if (resetAfter) "六角棋 · 新局设置" else "六角棋 · 设置", cfg, firstLabels) {
            OtherPlayPanels.save(this, boardKey, cfg)
            view.flipped = cfg.flipped
            if (resetAfter) reset() else {
                aiGen++; hintGen++; hintCell = -1
                if (!cfg.pvp && turn == 2 && !over) aiTurn() else update()
            }
        }
    }

    private fun reset() {
        aiGen++; hintGen++
        undo.clear()
        board = IntArray(HexRules.CELLS)
        turn = if (cfg.secondFirst) 2 else 1
        over = false; winner = 0; hintCell = -1
        update()
        if (!cfg.pvp && turn == 2) aiTurn()
    }

    private fun place(idx: Int, side: Int) {
        board[idx] = side
        hintCell = -1
        val w = HexRules.winner(board)
        if (w != 0) { winner = w; over = true; return }
        turn = 3 - side
        if (board.none { it == 0 }) { over = true; winner = 0 }
    }

    private fun onTap(idx: Int) {
        if (over || !isHumanTurn() || board[idx] != 0) return
        hintGen++
        undo.record(exportSnapshot())
        place(idx, turn)
        update()
        if (!over && !cfg.pvp && turn == 2) aiTurn()
    }

    private fun onUndo() {
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        aiGen++; hintGen++
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun aiBudget(): Long = when (cfg.aiLevel) { 0 -> 260L; 2 -> 1300L; else -> 750L }

    private fun aiTurn() {
        if (over || cfg.pvp || turn != 2) return
        val gen = ++aiGen
        val snap = board.copyOf()
        val level = cfg.aiLevel
        val budget = aiBudget()
        update()
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) { HexAi.bestMove(snap, 2, level, budget) }
            if (gen != aiGen || over || turn != 2 || !board.contentEquals(snap)) return@launch
            if (mv >= 0) place(mv, 2)
            update()
        }
    }

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (!isHumanTurn()) { Toast.makeText(this, "电脑正在思考，请稍候", Toast.LENGTH_SHORT).show(); return }
        val side = turn
        val gen = ++hintGen
        val snap = board.copyOf()
        val (_, time) = OtherPlayPanels.hintBudget(cfg)
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) { HexAi.bestMove(snap, side, 1, time.coerceAtMost(900L)) }
            if (gen != hintGen || over || turn != side || !board.contentEquals(snap)) return@launch
            if (mv < 0) { Toast.makeText(this@HexActivity, "没有可下的位置", Toast.LENGTH_SHORT).show(); return@launch }
            hintCell = mv
            Toast.makeText(this@HexActivity, "提示：建议下在 第${mv / HexRules.N + 1}行 第${mv % HexRules.N + 1}列（橙色框）", Toast.LENGTH_LONG).show()
            update()
        }
    }

    private fun update() {
        view.setBoard(board, hintCell)
        val hintText = if (hintCell >= 0) "提示：第${hintCell / HexRules.N + 1}行 第${hintCell % HexRules.N + 1}列" else null
        tvStatus.text = when {
            over && winner == 0 -> "棋盘已满，平局"
            over && cfg.pvp -> if (winner == 1) "红方获胜！" else "蓝方获胜！"
            over -> if (winner == 1) "你赢了！" else "电脑获胜"
            cfg.pvp -> "${if (turn == 1) "红方" else "蓝方"}回合 · 红连左右，蓝连上下"
            turn == 1 -> hintText ?: "你的回合（红方 · 左→右连线）"
            else -> "电脑思考中…（蓝方 · 上→下连线）"
        }
        persist()
    }

    private inner class HexView(c: Context) : View(c) {
        private var b = IntArray(HexRules.CELLS)
        private var hint = -1
        var flipped = false
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val path = Path()
        private var cellW = 0f; private var baseX = 0f; private var baseY = 0f; private var dy = 0f; private var rad = 0f

        fun setBoard(board: IntArray, hintCell: Int) { b = board.copyOf(); hint = hintCell; invalidate() }

        private fun cx(r: Int, c: Int) = baseX + (c + r * 0.5f) * cellW
        private fun cy(r: Int) = baseY + r * dy

        private fun hexPath(x: Float, y: Float, radius: Float) {
            path.reset()
            for (k in 0 until 6) {
                val ang = Math.toRadians(-90.0 + 60.0 * k)
                val px = x + radius * cos(ang).toFloat()
                val py = y + radius * sin(ang).toFloat()
                if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            path.close()
        }

        override fun onDraw(canvas: Canvas) {
            val n = HexRules.N
            val availW = width.toFloat(); val availH = height.toFloat()
            cellW = minOf(availW * 0.94f / (1.5f * n - 0.5f), availH * 0.94f / (0.8660254f * (n - 1) + 1.1547005f))
            rad = cellW / sqrt(3f)
            dy = 0.8660254f * cellW
            val totalW = cellW * (1.5f * n - 0.5f)
            val totalH = (n - 1) * dy + 2f * rad
            baseX = (availW - totalW) / 2f + cellW / 2f
            baseY = (availH - totalH) / 2f + rad
            canvas.save()
            if (flipped) { canvas.translate(availW, availH); canvas.rotate(180f) }
            for (r in 0 until n) for (c in 0 until n) {
                val idx = r * n + c
                val x = cx(r, c); val y = cy(r)
                hexPath(x, y, rad * 0.98f)
                fill.style = Paint.Style.FILL
                fill.color = if ((r + c) % 2 == 0) Color.parseColor("#EAD8AE") else Color.parseColor("#E2CD9D")
                canvas.drawPath(path, fill)
                stroke.color = Color.parseColor("#795548"); stroke.strokeWidth = cellW * 0.035f
                canvas.drawPath(path, stroke)
                val p = b[idx]
                if (p != 0) {
                    fill.color = Color.parseColor("#55000000")
                    canvas.drawCircle(x + rad * 0.06f, y + rad * 0.08f, rad * 0.63f, fill)
                    fill.color = if (p == 1) Color.parseColor("#C62828") else Color.parseColor("#1565C0")
                    canvas.drawCircle(x, y, rad * 0.62f, fill)
                    stroke.color = Color.parseColor("#FFF8E1"); stroke.strokeWidth = rad * 0.10f
                    canvas.drawCircle(x, y, rad * 0.56f, stroke)
                    fill.color = Color.parseColor("#55FFFFFF")
                    canvas.drawCircle(x - rad * 0.18f, y - rad * 0.20f, rad * 0.16f, fill)
                }
                if (idx == hint) {
                    hexPath(x, y, rad * 0.88f)
                    stroke.color = Color.parseColor("#FF6D00"); stroke.strokeWidth = cellW * 0.10f
                    canvas.drawPath(path, stroke)
                }
            }
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action != MotionEvent.ACTION_DOWN || cellW <= 0f) return true
            var tx = event.x; var ty = event.y
            if (flipped) { tx = width - tx; ty = height - ty }
            var best = -1; var bestD = Float.MAX_VALUE
            for (r in 0 until HexRules.N) for (c in 0 until HexRules.N) {
                val dx = tx - cx(r, c); val dyy = ty - cy(r)
                val d = dx * dx + dyy * dyy
                if (d < bestD) { bestD = d; best = r * HexRules.N + c }
            }
            if (best >= 0 && bestD <= (cellW * 0.55f) * (cellW * 0.55f)) onTap(best)
            return true
        }
    }
}