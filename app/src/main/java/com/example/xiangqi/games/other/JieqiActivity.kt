package com.example.xiangqi.games.other

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 揭棋（官方规则）：9×10 中国象棋盘，除将/帅明置外双方 15 枚暗子在本方原点位洗乱。
 * 暗子第一步按“原位置兵种”走并翻开；翻开后的士可出九宫、象可过河；马蹩腿、象塞眼照常生效。
 * 不能送将；吃将、将死或令对方无合法着法获胜。
 */
class JieqiActivity : AppCompatActivity() {
    companion object { fun start(c: Context) = c.startActivity(Intent(c, JieqiActivity::class.java)) }

    private val cols = JieqiRules.COLS
    private val rows = JieqiRules.ROWS
    private val redNames = arrayOf("", "帅", "车", "炮", "马", "相", "仕", "兵")
    private val blackNames = arrayOf("", "将", "车", "炮", "马", "象", "士", "卒")
    private lateinit var state: JieqiRules.State
    private var turn = 1 // 1 红（人），2 黑（电脑）
    private var selected = -1
    private var over = false
    private var message = ""
    private var hintFrom = -1
    private var hintTo = -1
    private var hintMsg: String? = null
    private lateinit var boardView: JqView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "jieqi"
    private var hintGen = 0

    private fun side(code: Int) = JieqiRules.side(code)
    private fun type(code: Int) = JieqiRules.type(code)
    private fun idx(r: Int, c: Int) = r * cols + c

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_other_play)
        applyOtherPlayInsets()
        cfg = OtherPlayPanels.load(this, boardKey)
        dialogs = DialogManager(this, findViewById(R.id.overlayContainer))
        findViewById<android.widget.FrameLayout>(R.id.overlayContainer).apply {
            isClickable = true
            setOnClickListener { dialogs.back() }
        }
        findViewById<TextView>(R.id.tvTitle).text = "揭棋"
        tvStatus = findViewById(R.id.tvStatus)
        boardView = JqView(this).also { it.flipped = cfg.flipped }
        findViewById<FrameLayout>(R.id.boardHost).addView(boardView)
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

    private fun exportSnapshot(): String = listOf(
        state.board.joinToString(","),
        state.revealed.joinToString("") { if (it) "1" else "0" },
        state.origin.joinToString(","),
        turn.toString(), if (over) "1" else "0", message.replace("|", "｜")
    ).joinToString("|")

    private fun persist() {
        if (!::boardView.isInitialized || !::tvStatus.isInitialized || !::state.isInitialized) return
        GameStore.put(this, "jieqi_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "jieqi_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 6)
        if (p.size < 6) return false
        val b = p[0].split(",").map { it.toIntOrNull() ?: return false }
        val o = p[2].split(",").map { it.toIntOrNull() ?: return false }
        if (b.size != JieqiRules.N || o.size != JieqiRules.N) return false
        if (b.any { it != 0 && it !in 1..7 && it !in 11..17 }) return false
        if (o.any { it !in 0..7 }) return false
        if (p[1].length != JieqiRules.N || p[1].any { it != '0' && it != '1' }) return false
        val t = p[3].toIntOrNull() ?: return false
        if (t !in 1..2) return false
        val rev = BooleanArray(JieqiRules.N) { p[1][it] == '1' }
        state = JieqiRules.State(b.toIntArray(), rev, o.toIntArray())
        turn = t
        over = p[4] == "1"
        message = p[5]
        hintGen++
        selected = -1
        clearHint()
        update()
        if (!over && !cfg.pvp && turn == 2) aiTurn()
        return true
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun showConfig(resetAfter: Boolean) {
        if (!dialogs.isOpen) {
            OtherPlayPanels.show(dialogs, if (resetAfter) "揭棋 · 新局设置" else "揭棋 · 设置", cfg) {
                OtherPlayPanels.save(this, boardKey, cfg)
                boardView.flipped = cfg.flipped
                if (resetAfter) reset() else { if (!cfg.pvp && turn == 2) aiTurn() else update() }
            }
        }
    }

    private fun reset() {
        hintGen++
        undo.clear()
        state = JieqiRules.initialState()
        turn = if (cfg.secondFirst) 2 else 1
        selected = -1; over = false; message = ""
        clearHint()
        update()
        if (!cfg.pvp && turn == 2) aiTurn()
    }

    private fun clearHint() {
        hintFrom = -1; hintTo = -1; hintMsg = null
    }

    private fun pieceLabelAt(i: Int): String {
        val code = state.board[i]
        if (code == 0) return "空位"
        if (!state.revealed[i]) {
            // 暗子不暴露真实兵种，只按明面“暗子”与原位兵种描述。
            val originType = state.origin[i]
            val isRed = side(code) == 1
            val originName = if (isRed) redNames[originType] else blackNames[originType]
            return "暗子（原位${originName}）"
        }
        return if (side(code) == 1) redNames[type(code)] else blackNames[type(code)]
    }

    private fun isHumanTurn(): Boolean = cfg.pvp || turn == 1

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (!isHumanTurn()) { Toast.makeText(this, "电脑正在走棋，请稍候", Toast.LENGTH_SHORT).show(); return }
        val side = turn
        val gen = ++hintGen
        val snap = state.clone()
        val (_, time) = OtherPlayPanels.hintBudget(cfg)
        Toast.makeText(this, "正在计算提示…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) { JieqiAi.bestMove(snap, side, time) }
            if (gen != hintGen || over || turn != side || !state.board.contentEquals(snap.board) || !state.revealed.contentEquals(snap.revealed)) return@launch
            if (mv == null) {
                Toast.makeText(this@JieqiActivity, "当前没有合法走法", Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (legalMoves(side).none { it.first == mv.first && it.second == mv.second }) {
                Toast.makeText(this@JieqiActivity, "提示与当前局面不一致，请重试", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val from = mv.first; val to = mv.second
            hintFrom = from; hintTo = to
            selected = from
            val hiddenInvolved = !state.revealed[from] || (state.board[to] != 0 && !state.revealed[to])
            val hiddenNote = if (hiddenInvolved) "；暗子身份未知，按概率评估" else ""
            hintMsg = "提示：${pieceLabelAt(from)} ${from / cols + 1}行${from % cols + 1}列 → ${to / cols + 1}行${to % cols + 1}列（${pieceLabelAt(to)}$hiddenNote；已选中起点，点目标格即可）"
            Toast.makeText(this@JieqiActivity, hintMsg, Toast.LENGTH_LONG).show()
            update()
        }
    }

    private fun legalMoves(side: Int): List<Pair<Int, Int>> = JieqiRules.legalMoves(state, side)

    private fun applyMove(from: Int, to: Int) {
        hintGen++
        clearHint()
        val mover = turn
        val target = state.board[to]
        val capturedKing = target != 0 && type(target) == 1
        JieqiRules.applyMove(state, from, to)
        selected = -1
        if (capturedKing) {
            over = true
            message = when {
                cfg.pvp -> (if (mover == 1) "红方" else "黑方") + "吃掉对方将帅，获胜！"
                side(target) == 2 -> "你吃掉对方将，获胜！"
                else -> "你的帅被吃，输了"
            }
            update(); return
        }
        turn = 3 - turn
        // 官方揭棋：将死对方或令对方无合法着法（无子可动）均判负。
        if (legalMoves(turn).isEmpty()) {
            over = true
            message = when {
                cfg.pvp -> (if (mover == 1) "红方" else "黑方") + "将死/困死对方，获胜！"
                turn == 2 -> "你已将死/困死对方，获胜！"
                else -> "你被将死/无子可动，输了"
            }
            update(); return
        }
        if (!cfg.pvp && turn == 2) aiTurn() else update()
    }

    private fun pieceValue(code: Int): Int = when (type(code)) {
        1 -> 100000; 2 -> 400; 3 -> 220; 4 -> 200; 5 -> 80; 6 -> 80; else -> 40
    }

    private fun aiTurn() {
        if (over || cfg.pvp) return
        val (_, time) = OtherPlayPanels.aiBudget(cfg)
        val best = JieqiAi.bestMove(state, 2, time)
        if (best == null) { over = true; message = "电脑无子可动，你赢了！"; update(); return }
        applyMove(best.first, best.second)
    }

    private fun onTap(r: Int, c: Int) {
        if (over || !isHumanTurn()) return
        val side = turn
        val i = idx(r, c)
        if (selected >= 0) {
            val mv = legalMoves(side).firstOrNull { it.first == selected && it.second == i }
            if (mv != null) {
                undo.record(exportSnapshot())
                applyMove(mv.first, mv.second)
                return
            }
        }
        hintGen++
        clearHint()
        selected = if (this.side(state.board[i]) == side) i else -1
        update()
    }

    private fun onUndo() {
        if (selected >= 0) {
            selected = -1; hintGen++; clearHint()
            Toast.makeText(this, "已取消棋子选择", Toast.LENGTH_SHORT).show()
            update()
            return
        }
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun update() {
        if (!over) message = hintMsg ?: when {
            cfg.pvp && turn == 2 -> "黑方回合 · 点暗子/棋子后点目标"
            cfg.pvp -> "红方回合 · 点暗子/棋子后点目标，首次移动自动翻开"
            turn == 1 -> "你的回合（红方）· 点暗子/棋子后点目标，首次移动自动翻开"
            else -> "电脑思考中…"
        }
        tvStatus.text = message
        boardView.invalidate()
        persist()
    }

    private inner class JqView(c: Context) : View(c) {
        private val boardPaint = Paint().apply { color = Color.parseColor("#E7C586") }
        private val linePaint = Paint().apply { color = Color.parseColor("#4A2E12"); style = Paint.Style.STROKE; strokeWidth = 2f }
        private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C62828") }
        private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#212121") }
        private val backPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#6D4C41") }
        private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66FFD54F") }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFFF6D00"); style = Paint.Style.STROKE; strokeWidth = 5f
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
        private var cell = 0f; private var ox = 0f; private var oy = 0f
        var flipped = false

        override fun onDraw(canvas: Canvas) {
            canvas.save()
            if (flipped) { canvas.translate(width.toFloat(), height.toFloat()); canvas.rotate(180f) }
            cell = minOf(width / (cols + 0.8f), height / (rows + 0.8f))
            ox = (width - cols * cell) / 2f; oy = (height - rows * cell) / 2f
            canvas.drawRect(ox - cell * 0.4f, oy - cell * 0.4f, ox + cols * cell + cell * 0.4f, oy + rows * cell + cell * 0.4f, boardPaint)
            for (r in 0 until rows) for (c0 in 0 until cols) {
                val l = ox + c0 * cell; val t = oy + r * cell
                canvas.drawRect(l, t, l + cell, t + cell, linePaint)
            }
            for (i in 0 until JieqiRules.N) {
                val code = state.board[i]
                if (code == 0) continue
                val r = i / cols; val c0 = i % cols
                val cx = ox + (c0 + 0.5f) * cell; val cy = oy + (r + 0.5f) * cell
                val rad = cell * 0.42f
                val isRevealed = state.revealed[i]
                val color = if (!isRevealed) backPaint else if (side(code) == 1) redPaint else blackPaint
                canvas.drawCircle(cx, cy, rad, color)
                if (selected == i) canvas.drawCircle(cx, cy, rad * 1.12f, selPaint)
                if (i == hintFrom || i == hintTo) canvas.drawCircle(cx, cy, rad * 1.16f, hintPaint)
                textPaint.textSize = cell * 0.42f
                val txt = if (!isRevealed) "暗" else if (side(code) == 1) redNames[type(code)] else blackNames[type(code)]
                canvas.drawText(txt, cx, cy + cell * 0.15f, textPaint)
            }
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN && cell > 0f) {
                val tx = if (flipped) width - event.x else event.x
                val ty = if (flipped) height - event.y else event.y
                val fc = (tx - ox) / cell; val fr = (ty - oy) / cell
                if (fc >= 0f && fr >= 0f && fc < cols && fr < rows) {
                    onTap(fr.toInt(), fc.toInt())
                }
            }
            return true
        }
    }
}