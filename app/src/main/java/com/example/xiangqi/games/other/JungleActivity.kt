package com.example.xiangqi.games.other

import com.example.xiangqi.i18n.I18n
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

/** 斗兽棋（Jungle）：7×9 棋盘，含河流、兽穴、陷阱、狮虎跳河、鼠吃象。 */
class JungleActivity : AppCompatActivity() {
    companion object { fun start(c: Context) = c.startActivity(Intent(c, JungleActivity::class.java)) }
    private val rows = 9; private val cols = 7
    private val names = arrayOf("", "鼠", "猫", "狗", "狼", "豹", "虎", "狮", "象")
    private var board = Array(rows) { IntArray(cols) }
    private var turn = 1 // 1 红（人）向上，-1 黑（电脑）向下
    private var selected = -1
    private var over = false
    private var message = ""
    private var aiGen = 0
    private var hintGen = 0
    private var hintFrom = -1
    private var hintTo = -1
    private var hintMsg: String? = null
    private lateinit var boardView: JungleView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "jungle"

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
        findViewById<TextView>(R.id.tvTitle).text = "斗兽棋"
        tvStatus = findViewById(R.id.tvStatus)
        boardView = JungleView(this).also { it.flipped = cfg.flipped }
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

    private fun exportSnapshot(): String {
        val flat = flatBoard().joinToString(",")
        return listOf(flat, turn.toString(), if (over) "1" else "0", message.replace("|", "｜")).joinToString("|")
    }

    private fun persist() {
        if (!::boardView.isInitialized || !::tvStatus.isInitialized) return
        GameStore.put(this, "jungle_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "jungle_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 4)
        if (p.size < 4) return false
        val vals = p[0].split(",").map { it.toIntOrNull() ?: return false }
        if (vals.size != rows * cols || vals.any { it !in -8..8 }) return false
        val t = p[1].toIntOrNull() ?: return false
        if (t != 1 && t != -1) return false
        for (r in 0 until rows) for (c in 0 until cols) board[r][c] = vals[r * cols + c]
        turn = t
        over = p[2] == "1"
        message = p[3]
        aiGen++
        hintGen++
        selected = -1
        clearHint()
        update()
        if (!over && !cfg.pvp && turn == -1) aiTurn()
        return true
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun showConfig(resetAfter: Boolean) {
        if (!dialogs.isOpen) {
            OtherPlayPanels.show(dialogs, if (resetAfter) "斗兽棋 · 新局设置" else "斗兽棋 · 设置", cfg) {
                OtherPlayPanels.save(this, boardKey, cfg)
                boardView.flipped = cfg.flipped
                if (resetAfter) reset() else { if (!cfg.pvp && turn == -1) aiTurn() else update() }
            }
        }
    }

    private fun reset() {
        aiGen++
        hintGen++
        undo.clear()
        for (r in 0 until rows) for (c in 0 until cols) board[r][c] = 0
        // 官方标准开局（7×9，中心对称）：
        // 底线两角为狮虎；第二行（从本方底线数第2行）是狗/猫；第三行外侧是鼠/象，中间是豹/狼。
        // 黑方（电脑）在上方：虎 a9、狮 g9；猫 b8、狗 f8；象 a7、狼 c7、豹 e7、鼠 g7。
        board[0][0] = -6; board[0][6] = -7
        board[1][1] = -2; board[1][5] = -3
        board[2][0] = -8; board[2][2] = -4; board[2][4] = -5; board[2][6] = -1
        // 红方（人）在下方：狮 a1、虎 g1；狗 b2、猫 f2；鼠 a3、豹 c3、狼 e3、象 g3。
        board[8][0] = 7; board[8][6] = 6
        board[7][1] = 3; board[7][5] = 2
        board[6][0] = 1; board[6][2] = 5; board[6][4] = 4; board[6][6] = 8
        turn = if (cfg.secondFirst) -1 else 1; selected = -1; over = false; message = ""
        clearHint()
        update()
        if (!cfg.pvp && turn == -1) aiTurn()
    }

    private fun flatBoard(): IntArray = IntArray(rows * cols) { i -> board[i / cols][i % cols] }

    private fun clearHint() {
        hintFrom = -1; hintTo = -1; hintMsg = null
    }

    private fun isHumanTurn(): Boolean = cfg.pvp || turn == 1

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (!isHumanTurn()) { Toast.makeText(this, "电脑正在走棋，请稍候", Toast.LENGTH_SHORT).show(); return }
        val side = turn
        val gen = ++hintGen
        val snapshot = flatBoard()
        val (depth, time) = OtherPlayPanels.hintBudget(cfg)
        Toast.makeText(this, "正在计算提示…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) { JungleAi.bestMove(snapshot, side, depth, time) }
            if (gen != hintGen || over || turn != side || !flatBoard().contentEquals(snapshot)) return@launch
            if (mv == null) {
                Toast.makeText(this@JungleActivity, "当前没有合法走法", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val from = mv.first; val to = mv.second
            val name = names[kotlin.math.abs(snapshot[from])]
            val target = if (snapshot[to] == 0) "空位" else names[kotlin.math.abs(snapshot[to])]
            hintFrom = from; hintTo = to
            selected = from
            hintMsg = "提示：建议把 ${from / cols + 1}行${from % cols + 1}列 的$name 走到 ${to / cols + 1}行${to % cols + 1}列（目标：$target；已选中起点，点目标格即可）"
            Toast.makeText(this@JungleActivity, hintMsg, Toast.LENGTH_LONG).show()
            update()
        }
    }

    private fun inBoard(r: Int, c: Int) = r in 0 until rows && c in 0 until cols
    // 标准斗兽棋棋盘共 9 行（0..8），每条河占中间 3 行（3、4、5）× 2 列
    private fun isWater(r: Int, c: Int) = r in 3..5 && (c == 1 || c == 2 || c == 4 || c == 5)
    private fun isDen(r: Int, c: Int) = (r == 0 && c == 3) || (r == 8 && c == 3)
    private fun isTrap(r: Int, c: Int) =
        (r == 0 && (c == 2 || c == 4)) || (r == 1 && c == 3) ||
        (r == 8 && (c == 2 || c == 4)) || (r == 7 && c == 3)

    /** 陷阱只削弱进入对方陷阱的棋子；站在己方陷阱里的棋子不受影响。上方陷阱归黑方(-1)，下方归红方(1)。 */
    private fun trapOwner(r: Int, c: Int): Int = if (r <= 1) -1 else 1

    private fun owner(p: Int) = if (p > 0) 1 else if (p < 0) -1 else 0

    private fun canCapture(att: Int, def: Int, tr: Int, tc: Int): Boolean {
        val a = kotlin.math.abs(att); val d = kotlin.math.abs(def)
        val dd = if (isTrap(tr, tc) && owner(att) == trapOwner(tr, tc)) 0 else d
        if (a == 1 && dd == 8) return true
        if (a == 8 && dd == 1) return false
        return a >= dd
    }

    private fun legalMoves(side: Int): List<Triple<Int, Int, Int>> {
        val out = ArrayList<Triple<Int, Int, Int>>()
        for (r in 0 until rows) for (c in 0 until cols) {
            val p = board[r][c]
            if (owner(p) != side) continue
            val rank = kotlin.math.abs(p)
            val dirs = arrayOf(intArrayOf(1,0), intArrayOf(-1,0), intArrayOf(0,1), intArrayOf(0,-1))
            for (d in dirs) {
                val nr = r + d[0]; val nc = c + d[1]
                if (!inBoard(nr, nc)) continue
                // 狮/虎跳河：横、竖两个方向都允许跨过整条河（横向 2 格宽 / 纵向 3 格高的河面）
                if ((rank == 6 || rank == 7) && isWater(nr, nc)) {
                    var jr = nr; var jc = nc; var rat = false
                    while (inBoard(jr, jc) && isWater(jr, jc)) {
                        // 河里的老鼠不分敌我都会挡住狮虎跳河
                        if (kotlin.math.abs(board[jr][jc]) == 1) rat = true
                        jr += d[0]; jc += d[1]
                    }
                    if (!rat && inBoard(jr, jc)) {
                        val q = board[jr][jc]
                        if (q == 0 || (owner(q) != side && canCapture(p, q, jr, jc)))
                            out.add(Triple(r * cols + c, jr * cols + jc, r))
                    }
                    continue
                }
                if (isWater(nr, nc) && rank != 1) continue // 只有鼠能下水
                // 双方都不能进入自己的兽穴（即使兽穴为空）
                if (isDen(nr, nc) && ((nr == 0 && side == -1) || (nr == 8 && side == 1))) continue
                val q = board[nr][nc]
                if (q == 0) {
                    out.add(Triple(r * cols + c, nr * cols + nc, r))
                } else if (owner(q) == -side) {
                    // 鼠在水里不能吃岸上的子；岸上的鼠也不能吃水里的鼠
                    if (rank == 1 && isWater(r, c) && !isWater(nr, nc)) continue
                    if (rank == 1 && !isWater(r, c) && isWater(nr, nc)) continue
                    if (canCapture(p, q, nr, nc)) out.add(Triple(r * cols + c, nr * cols + nc, r))
                }
            }
        }
        return out
    }

    private fun applyMove(from: Int, to: Int) {
        hintGen++
        clearHint()
        val fr = from / cols; val fc = from % cols; val tr = to / cols; val tc = to % cols
        val p = board[fr][fc]
        board[fr][fc] = 0
        board[tr][tc] = p
        selected = -1
        // 胜负：进对方兽穴或吃光
        if ((p > 0 && tr == 0 && tc == 3) || (p < 0 && tr == 8 && tc == 3)) {
            over = true
            message = when {
                cfg.pvp -> (if (p > 0) "红方" else "黑方") + "攻入兽穴，获胜！"
                p > 0 -> "你攻入兽穴，赢了！"
                else -> "电脑攻入你的兽穴，你输了"
            }
            update(); return
        }
        val aliveBlack = board.any { row -> row.any { it < 0 } }
        val anyRed = (0 until rows).any { r -> (0 until cols).any { c -> board[r][c] > 0 } }
        if (!aliveBlack || !anyRed) {
            over = true
            message = when {
                cfg.pvp -> (if (anyRed) "红方" else "黑方") + "吃光对方棋子，获胜！"
                anyRed -> "你吃光对方棋子，赢了！"
                else -> "电脑吃光你的棋子，你输了"
            }
            update(); return
        }
        turn = -turn
        // 官方规则：轮到一方时若所有棋子均无法行动，该方判负。
        if (legalMoves(turn).isEmpty()) {
            over = true
            message = when {
                cfg.pvp -> (if (turn == 1) "红方" else "黑方") + "无子可走，对方获胜"
                turn == 1 -> "你无子可走，电脑赢了"
                else -> "电脑无子可走，你赢了！"
            }
            update(); return
        }
        if (!cfg.pvp && turn == -1) { aiTurn(); update() } else update()
    }

    private fun aiTurn() {
        if (over || cfg.pvp) return
        aiGen++
        val gen = aiGen
        val flat = IntArray(JungleAi.N) { i -> board[i / cols][i % cols] }
        val (depth, time) = OtherPlayPanels.aiBudget(cfg)
        update()
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) { JungleAi.bestMove(flat, -1, depth, time) }
            if (gen != aiGen || over || turn != -1) return@launch
            if (mv == null) { over = true; message = "电脑无子可走，你赢了！"; update(); return@launch }
            applyMove(mv.first, mv.second)
        }
    }

    private fun onTap(r: Int, c: Int) {
        if (over || !isHumanTurn()) return
        val side = turn
        val p = board[r][c]
        val idx = r * cols + c
        if (selected >= 0) {
            val mv = legalMoves(side).firstOrNull { it.first == selected && it.second == idx }
            if (mv != null) {
                undo.record(exportSnapshot())
                applyMove(mv.first, mv.second)
                return
            }
        }
        hintGen++
        clearHint()
        selected = if (owner(p) == side) idx else -1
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
        aiGen++; hintGen++
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun update() {
        if (!over) message = hintMsg ?: when {
            cfg.pvp && turn == -1 -> "黑方回合 · 选棋子再点目标格"
            cfg.pvp -> "红方回合 · 选棋子再点目标格"
            turn == 1 -> "你的回合（红方）· 选棋子再点目标格"
            else -> "电脑思考中…"
        }
        tvStatus.text = message
        boardView.invalidate()
        persist()
    }

    private inner class JungleView(c: Context) : View(c) {
        private val cellPaint = Paint().apply { color = Color.parseColor("#F2D9A6") }
        private val waterPaint = Paint().apply { color = Color.parseColor("#5DADE2") }
        private val gridPaint = Paint().apply { color = Color.parseColor("#5D4037"); style = Paint.Style.STROKE; strokeWidth = 2f }
        private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C62828") }
        private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#212121") }
        private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66FFD54F") }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFFF6D00"); style = Paint.Style.STROKE; strokeWidth = 5f
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 34f }
        private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#6D4C41"); textAlign = Paint.Align.CENTER; textSize = 24f }
        private var cell = 0f; private var ox = 0f; private var oy = 0f
        var flipped = false

        override fun onDraw(canvas: Canvas) {
            canvas.save()
            if (flipped) { canvas.translate(width.toFloat(), height.toFloat()); canvas.rotate(180f) }
            cell = minOf(width / cols.toFloat(), height / rows.toFloat())
            ox = (width - cols * cell) / 2f; oy = (height - rows * cell) / 2f
            for (r in 0 until rows) for (c in 0 until cols) {
                val l = ox + c * cell; val t = oy + r * cell
                canvas.drawRect(l, t, l + cell, t + cell, if (isWater(r, c)) waterPaint else cellPaint)
                if (isDen(r, c)) canvas.drawText(I18n.tr(context, "穴"), l + cell / 2, t + cell * 0.62f, markPaint)
                else if (isTrap(r, c)) canvas.drawText(I18n.tr(context, "阱"), l + cell / 2, t + cell * 0.62f, markPaint)
                canvas.drawRect(l, t, l + cell, t + cell, gridPaint)
            }
            if (selected >= 0) {
                val r = selected / cols; val c = selected % cols
                canvas.drawRect(ox + c * cell, oy + r * cell, ox + (c + 1) * cell, oy + (r + 1) * cell, selPaint)
            }
            for (idx in intArrayOf(hintFrom, hintTo)) {
                if (idx < 0) continue
                val r = idx / cols; val c = idx % cols
                val inset = cell * 0.06f
                canvas.drawRect(ox + c * cell + inset, oy + r * cell + inset,
                    ox + (c + 1) * cell - inset, oy + (r + 1) * cell - inset, hintPaint)
            }
            for (r in 0 until rows) for (c in 0 until cols) {
                val p = board[r][c]
                if (p == 0) continue
                val cx = ox + (c + 0.5f) * cell; val cy = oy + (r + 0.5f) * cell
                canvas.drawCircle(cx, cy, cell * 0.42f, if (p > 0) redPaint else blackPaint)
                textPaint.textSize = cell * 0.42f
                canvas.drawText(names[kotlin.math.abs(p)], cx, cy + cell * 0.15f, textPaint)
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