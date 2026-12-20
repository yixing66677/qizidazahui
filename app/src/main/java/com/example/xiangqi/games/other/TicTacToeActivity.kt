package com.example.xiangqi.games.other

import android.os.Bundle
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.xiangqi.DialogManager
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import kotlin.random.Random

/** 井字棋：3×3，支持人机/双人、先后手、电脑等级、提示等级与翻转棋盘。 */
class TicTacToeActivity : AppCompatActivity() {
    companion object { fun start(c: Context) = c.startActivity(Intent(c, TicTacToeActivity::class.java)) }

    private var board = IntArray(9)
    private var turn = 1 // 1 = X（先手），2 = O（后手）
    private var over = false
    private var hintCell = -1
    private var hintMsg: String? = null
    private lateinit var boardView: TttView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "tictactoe"
    private val firstLabels = listOf("先手（X）先走", "后手（O）先走")

    private fun isHumanTurn(): Boolean = cfg.pvp || turn == 1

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
        findViewById<TextView>(R.id.tvTitle).text = "井字棋"
        tvStatus = findViewById(R.id.tvStatus)
        boardView = TttView(this).also { it.flipped = cfg.flipped }
        findViewById<android.widget.FrameLayout>(R.id.boardHost).addView(boardView)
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
        board.joinToString(",") + "|" + turn + "|" + if (over) "1" else "0"

    private fun persist() {
        if (!::boardView.isInitialized || !::tvStatus.isInitialized) return
        GameStore.put(this, "tictactoe_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "tictactoe_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|")
        if (p.size < 3) return false
        val b = p[0].split(",").map { it.toIntOrNull() ?: return false }
        if (b.size != 9 || b.any { it !in 0..2 }) return false
        val t = p[1].toIntOrNull() ?: return false
        if (t !in 1..2) return false
        board = b.toIntArray()
        turn = t
        over = p[2] == "1"
        hintCell = -1; hintMsg = null
        if (over) {
            val w = TicTacToeLogic.winner(board)
            tvStatus.text = when {
                w == 0 -> "平局"
                cfg.pvp -> if (w == 1) "X 方获胜！" else "O 方获胜！"
                w == 1 -> "你赢了！"
                else -> "电脑获胜"
            }
            boardView.invalidate()
        } else {
            update()
            if (!cfg.pvp && turn == 2) aiMove()
        }
        return true
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun showConfig(resetAfter: Boolean) {
        if (!dialogs.isOpen) {
            OtherPlayPanels.show(dialogs, if (resetAfter) "井字棋 · 新局设置" else "井字棋 · 设置", cfg, firstLabels) {
                OtherPlayPanels.save(this, boardKey, cfg)
                boardView.flipped = cfg.flipped
                if (resetAfter) reset() else { if (!cfg.pvp && turn == 2 && !over) aiMove() else update() }
            }
        }
    }

    private fun reset() {
        undo.clear()
        board = IntArray(9)
        turn = if (cfg.secondFirst) 2 else 1
        over = false
        hintCell = -1; hintMsg = null
        update()
        if (!over && !cfg.pvp && turn == 2) aiMove()
    }

    private fun clearHint() {
        hintCell = -1; hintMsg = null
    }

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (!isHumanTurn()) { Toast.makeText(this, "电脑正在走棋，请稍候", Toast.LENGTH_SHORT).show(); return }
        val side = turn
        val cell = TicTacToeLogic.bestMove(board, side)
        if (cell < 0) { Toast.makeText(this, "当前没有可落子的位置", Toast.LENGTH_SHORT).show(); return }
        hintCell = cell
        hintMsg = "提示：建议下在 ${TicTacToeLogic.moveName(cell)}"
        Toast.makeText(this, hintMsg, Toast.LENGTH_SHORT).show()
        update()
    }

    private fun update() {
        if (over) return
        val w = TicTacToeLogic.winner(board)
        if (w != 0) {
            over = true
            hintCell = -1
            tvStatus.text = when {
                cfg.pvp -> if (w == 1) "X 方获胜！" else "O 方获胜！"
                w == 1 -> "你赢了！"
                else -> "电脑获胜"
            }
            boardView.invalidate(); persist(); return
        }
        if (TicTacToeLogic.isFull(board)) {
            over = true
            hintCell = -1
            tvStatus.text = "平局"
            boardView.invalidate(); persist(); return
        }
        tvStatus.text = hintMsg ?: when {
            cfg.pvp -> if (turn == 1) "X 方回合" else "O 方回合"
            turn == 1 -> "你的回合（X）"
            else -> "电脑思考中…"
        }
        boardView.invalidate()
        persist()
    }

    private fun tap(i: Int) {
        if (over || !isHumanTurn() || board[i] != 0) return
        clearHint()
        undo.record(exportSnapshot())
        val mover = turn
        board[i] = mover
        update()
        if (over) return
        turn = 3 - mover
        update()
        if (!over && !cfg.pvp && turn == 2) aiMove()
    }

    private fun onUndo() {
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun aiMove() {
        if (over || cfg.pvp || turn != 2) return
        if (TicTacToeLogic.winner(board) != 0 || TicTacToeLogic.isFull(board)) { update(); return }
        val empty = (0..8).filter { board[it] == 0 }
        if (empty.isEmpty()) { update(); return }
        val best = TicTacToeLogic.bestMove(board, 2)
        val chosen = when (cfg.aiLevel) {
            0 -> empty[Random.nextInt(empty.size)]
            1 -> if (empty.size > 2 && Random.nextInt(4) == 0) empty[Random.nextInt(empty.size)] else best
            else -> best
        }
        val cell = if (chosen in empty) chosen else empty.first()
        board[cell] = 2
        turn = 1
        update()
        // 双人同机时不会走到这里；人机模式下若 AI 先手落子后人类回合，状态已刷新。
    }

    private inner class TttView(c: Context) : View(c) {
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4A2E12"); strokeWidth = 8f; style = Paint.Style.STROKE }
        private val xPaint = linePaint
        private val oPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1565C0"); strokeWidth = 10f; style = Paint.Style.STROKE }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFFF6D00"); strokeWidth = 6f; style = Paint.Style.STROKE
        }
        private var cell = 0f; private var ox = 0f; private var oy = 0f
        var flipped = false

        override fun onDraw(canvas: Canvas) {
            canvas.save()
            if (flipped) { canvas.translate(width.toFloat(), height.toFloat()); canvas.rotate(180f) }
            cell = minOf(width, height) / 4f; ox = (width - cell * 3) / 2f; oy = (height - cell * 3) / 2f
            canvas.drawRect(ox, oy, ox + cell * 3, oy + cell * 3, Paint().apply { color = Color.parseColor("#E7C586") })
            for (i in 1..2) {
                canvas.drawLine(ox + i * cell, oy, ox + i * cell, oy + cell * 3, linePaint)
                canvas.drawLine(ox, oy + i * cell, ox + cell * 3, oy + i * cell, linePaint)
            }
            for (i in 0..8) {
                val cx = ox + (i % 3 + 0.5f) * cell; val cy = oy + (i / 3 + 0.5f) * cell
                val r = cell * 0.3f
                if (board[i] == 1) {
                    canvas.drawLine(cx - r, cy - r, cx + r, cy + r, xPaint)
                    canvas.drawLine(cx + r, cy - r, cx - r, cy + r, xPaint)
                } else if (board[i] == 2) canvas.drawCircle(cx, cy, r, oPaint)
                if (i == hintCell) {
                    val pad = cell * 0.10f
                    canvas.drawRect(ox + (i % 3) * cell + pad, oy + (i / 3) * cell + pad,
                        ox + (i % 3 + 1) * cell - pad, oy + (i / 3 + 1) * cell - pad, hintPaint)
                }
            }
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN) {
                val tx = if (flipped) width - event.x else event.x
                val ty = if (flipped) height - event.y else event.y
                val col = ((tx - ox) / cell).toInt(); val row = ((ty - oy) / cell).toInt()
                if (col in 0..2 && row in 0..2) tap(row * 3 + col)
            }
            return true
        }
    }
}