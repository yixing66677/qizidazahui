package com.example.xiangqi.games.other

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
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

/** Pentago（旋转五子棋）：先点空位放子，再点一个象限把它顺/逆时针转 90°，先五连者胜。 */
class PentagoActivity : AppCompatActivity() {
    companion object {
        fun start(c: Context) = c.startActivity(Intent(c, PentagoActivity::class.java))
    }

    private val quadNames = arrayOf("左上", "右上", "左下", "右下")

    private var board = IntArray(PentagoRules.CELLS)
    private var turn = 1
    private var over = false
    private var winner = 0
    private var pendingCell = -1
    private var pendingClockwise = true
    private var hint: PentagoRules.Move? = null
    private var aiGen = 0
    private var hintGen = 0
    private lateinit var view: PentagoView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "pentago"
    private val firstLabels = listOf("红方先走", "蓝方先走")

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
        findViewById<TextView>(R.id.tvTitle).text = "Pentago 旋转五子棋"
        tvStatus = findViewById(R.id.tvStatus)
        view = PentagoView(this).also { it.flipped = cfg.flipped }
        findViewById<FrameLayout>(R.id.boardHost).addView(view)
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfig(true) }
        findViewById<TextView>(R.id.btnSettings).apply {
            visibility = View.VISIBLE
            setOnClickListener { showConfig(false) }
        }
        findViewById<TextView>(R.id.btnExtra).apply {
            visibility = View.VISIBLE
            setOnClickListener { toggleDirection() }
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
        GameStore.put(this, "pentago_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "pentago_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 4)
        if (p.size < 4) return false
        val b = p[0].split(",").map { it.toIntOrNull() ?: return false }
        if (b.size != PentagoRules.CELLS || b.any { it !in 0..2 }) return false
        val t = p[1].toIntOrNull() ?: return false
        if (t !in 1..2) return false
        aiGen++; hintGen++
        board = b.toIntArray(); turn = t; over = p[2] == "1"; winner = p[3].toIntOrNull() ?: 0
        pendingCell = -1; pendingClockwise = true; hint = null
        if (!over) {
            val w1 = PentagoRules.hasFive(board, 1); val w2 = PentagoRules.hasFive(board, 2)
            if (w1 || w2) { over = true; winner = if (w1) 1 else 2 }
        }
        update()
        if (!over && !cfg.pvp && turn == 2) aiTurn()
        return true
    }

    override fun onPause() {
        super.onPause(); persist()
    }

    private fun showConfig(resetAfter: Boolean) {
        if (dialogs.isOpen) return
        OtherPlayPanels.show(dialogs, if (resetAfter) "Pentago · 新局设置" else "Pentago · 设置", cfg, firstLabels) {
            OtherPlayPanels.save(this, boardKey, cfg)
            view.flipped = cfg.flipped
            if (resetAfter) reset() else {
                aiGen++; hintGen++; hint = null; pendingCell = -1
                if (!cfg.pvp && turn == 2 && !over) aiTurn() else
                    Toast.makeText(this, "设置已保存（旋转在下一步落子后生效）", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun reset() {
        aiGen++; hintGen++
        undo.clear()
        board = IntArray(PentagoRules.CELLS)
        turn = if (cfg.secondFirst) 2 else 1
        over = false; winner = 0; pendingCell = -1; pendingClockwise = true; hint = null
        update()
        if (!cfg.pvp && turn == 2) aiTurn()
    }

    private fun toggleDirection() {
        pendingClockwise = !pendingClockwise
        Toast.makeText(this, "旋转方向：${if (pendingClockwise) "顺时针 90°" else "逆时针 90°"}", Toast.LENGTH_SHORT).show()
        update()
    }

    private fun moveText(m: PentagoRules.Move): String {
        val cell = m.cell
        return "在第${cell / 6 + 1}行第${cell % 6 + 1}列落子，再把${quadNames[m.quadrant]}象限${if (m.clockwise) "顺" else "逆"}时针转 90°"
    }

    private fun onTapCell(idx: Int) {
        if (over || !isHumanTurn()) return
        val side = turn
        if (pendingCell < 0) {
            if (board[idx] != 0) {
                Toast.makeText(this, "这里已经有棋子了，请点一个空格", Toast.LENGTH_SHORT).show(); return
            }
            pendingCell = idx
            hintGen++
            update()
            return
        }
        // 第二次点击：点哪个象限（点该象限内任意格子）就旋转哪个象限；点回刚选的格子也算选它所在象限
        val q = PentagoRules.quadrantOf(idx)
        val m = PentagoRules.Move(pendingCell, q, pendingClockwise)
        hintGen++
        undo.record(exportSnapshot())
        val nb = PentagoRules.applyMove(board, side, m)
        board = nb
        pendingCell = -1
        hint = null
        val w = PentagoRules.winnerAfter(board, side)
        if (w != 0) {
            over = true; winner = w
        } else if (board.none { it == 0 }) {
            over = true; winner = 0
        } else {
            turn = 3 - side
        }
        update()
        if (!over && !cfg.pvp && turn == 2) aiTurn()
    }

    private fun onUndo() {
        if (pendingCell >= 0) {
            pendingCell = -1; hint = null; hintGen++
            Toast.makeText(this, "已取消本次落子选择", Toast.LENGTH_SHORT).show()
            update()
            return
        }
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        aiGen++; hintGen++
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun aiBudget(): Long = when (cfg.aiLevel) { 0 -> 160L; 2 -> 1050L; else -> 520L }

    private fun aiTurn() {
        if (over || cfg.pvp || turn != 2) return
        val gen = ++aiGen
        val snap = board.copyOf()
        val level = cfg.aiLevel
        val budget = aiBudget()
        update()
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) { PentagoAi.bestMove(snap, 2, level, budget) }
            if (gen != aiGen || over || turn != 2 || !board.contentEquals(snap)) return@launch
            if (mv != null) {
                board = PentagoRules.applyMove(board, 2, mv)
                pendingCell = -1; hint = null
                val w = PentagoRules.winnerAfter(board, 2)
                if (w != 0) { over = true; winner = w }
                else if (board.none { it == 0 }) { over = true; winner = 0 }
                else turn = 1
            }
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
            val mv = withContext(Dispatchers.Default) { PentagoAi.bestMove(snap, side, 1, time.coerceIn(300L, 700L)) }
            if (gen != hintGen || over || turn != side || !board.contentEquals(snap)) return@launch
            if (mv == null) { Toast.makeText(this@PentagoActivity, "没有可下的位置", Toast.LENGTH_SHORT).show(); return@launch }
            hint = mv
            pendingCell = -1
            Toast.makeText(this@PentagoActivity, "提示：${moveText(mv)}", Toast.LENGTH_LONG).show()
            update()
        }
    }

    private fun update() {
        view.setData(board, pendingCell, hint)
        findViewById<TextView>(R.id.btnExtra).text = if (pendingClockwise) "顺转" else "逆转"
        tvStatus.text = when {
            over && winner == 0 -> "棋盘已满，平局"
            over && cfg.pvp -> "${if (winner == 1) "红方" else "蓝方"}连成五子，获胜！"
            over -> if (winner == 1) "你连成五子，赢了！" else "电脑连成五子，电脑获胜"
            pendingCell >= 0 -> "已选 第${pendingCell / 6 + 1}行第${pendingCell % 6 + 1}列 · 再点一个象限把它${if (pendingClockwise) "顺" else "逆"}时针转 90°"
            cfg.pvp -> "${if (turn == 1) "红方" else "蓝方"}回合 · 落一子并转一个象限"
            turn == 1 -> "你的回合（红方）· 先点空位落子，再点要旋转的象限"
            else -> "电脑思考中…（蓝方）"
        }
        persist()
    }

    private inner class PentagoView(c: Context) : View(c) {
        private var b = IntArray(PentagoRules.CELLS)
        private var pending = -1
        private var hintMove: PentagoRules.Move? = null
        var flipped = false
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private var ox = 0f; private var oy = 0f; private var cell = 0f

        fun setData(board: IntArray, pendingCell: Int, hint: PentagoRules.Move?) {
            b = board.copyOf(); pending = pendingCell; hintMove = hint; invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            cell = minOf(w, h) * 0.90f / 6f
            ox = (w - cell * 6f) / 2f; oy = (h - cell * 6f) / 2f
            canvas.save()
            if (flipped) { canvas.translate(w, h); canvas.rotate(180f) }
            // 外框
            fill.style = Paint.Style.FILL; fill.color = Color.parseColor("#3E2723")
            canvas.drawRoundRect(RectF(ox - cell * 0.06f, oy - cell * 0.10f, ox + cell * 6.06f, oy + cell * 6.10f), cell * 0.22f, cell * 0.22f, fill)
            // 四象限底色（轻微区分）
            for (q in 0 until 4) {
                val br = (q / 2) * 3; val bc = (q % 2) * 3
                fill.color = if (q == 0 || q == 3) Color.parseColor("#F1E2C3") else Color.parseColor("#E9D8B4")
                canvas.drawRect(ox + bc * cell, oy + br * cell, ox + (bc + 3) * cell, oy + (br + 3) * cell, fill)
            }
            // 细格线
            line.color = Color.parseColor("#A1887F"); line.strokeWidth = cell * 0.035f
            for (i in 0..6) {
                canvas.drawLine(ox + i * cell, oy, ox + i * cell, oy + cell * 6f, line)
                canvas.drawLine(ox, oy + i * cell, ox + cell * 6f, oy + i * cell, line)
            }
            // 象限分界粗线
            line.color = Color.parseColor("#5D4037"); line.strokeWidth = cell * 0.09f
            canvas.drawLine(ox + cell * 3f, oy, ox + cell * 3f, oy + cell * 6f, line)
            canvas.drawLine(ox, oy + cell * 3f, ox + cell * 6f, oy + cell * 3f, line)
            // 提示：推荐落点 + 象限
            hintMove?.let { m ->
                val q = m.quadrant
                val br = (q / 2) * 3; val bc = (q % 2) * 3
                line.color = Color.parseColor("#FF6D00"); line.strokeWidth = cell * 0.075f
                canvas.drawRect(ox + bc * cell + cell * 0.05f, oy + br * cell + cell * 0.05f,
                    ox + (bc + 3) * cell - cell * 0.05f, oy + (br + 3) * cell - cell * 0.05f, line)
                val cx = ox + (m.cell % 6 + 0.5f) * cell; val cy = oy + (m.cell / 6 + 0.5f) * cell
                canvas.drawCircle(cx, cy, cell * 0.40f, line)
            }
            // 待旋转的落子
            if (pending >= 0) {
                val cx = ox + (pending % 6 + 0.5f) * cell; val cy = oy + (pending / 6 + 0.5f) * cell
                line.color = Color.parseColor("#FFC107"); line.strokeWidth = cell * 0.08f
                canvas.drawCircle(cx, cy, cell * 0.42f, line)
            }
            // 棋子
            for (i in 0 until PentagoRules.CELLS) {
                val p = b[i]
                if (p == 0) continue
                val cx = ox + (i % 6 + 0.5f) * cell; val cy = oy + (i / 6 + 0.5f) * cell
                fill.color = Color.parseColor("#55000000")
                canvas.drawCircle(cx + cell * 0.04f, cy + cell * 0.06f, cell * 0.36f, fill)
                fill.color = if (p == 1) Color.parseColor("#C62828") else Color.parseColor("#1565C0")
                canvas.drawCircle(cx, cy, cell * 0.35f, fill)
                line.color = Color.parseColor("#FFF8E1"); line.strokeWidth = cell * 0.045f
                canvas.drawCircle(cx, cy, cell * 0.30f, line)
                fill.color = Color.parseColor("#55FFFFFF")
                canvas.drawCircle(cx - cell * 0.10f, cy - cell * 0.12f, cell * 0.09f, fill)
            }
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action != MotionEvent.ACTION_DOWN || cell <= 0f) return true
            var tx = event.x; var ty = event.y
            if (flipped) { tx = width - tx; ty = height - ty }
            val c = ((tx - ox) / cell).toInt(); val r = ((ty - oy) / cell).toInt()
            if (r !in 0..5 || c !in 0..5) return true
            onTapCell(r * 6 + c)
            return true
        }
    }
}