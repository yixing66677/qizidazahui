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

/** 步步为营 Quoridor（围栏棋）：9×9 棋盘、10 面围栏，内置 Alpha-Beta 本机 AI 与提示。 */
class QuoridorActivity : AppCompatActivity() {
    companion object {
        fun start(c: Context) = c.startActivity(Intent(c, QuoridorActivity::class.java))
    }

    private var pawns = QuoridorRules.initialPawns()
    private var walls = QuoridorRules.initialWallsLeft()
    private var hWalls = BooleanArray(64)
    private var vWalls = BooleanArray(64)
    private var turn = 1
    private var over = false
    private var winner = 0
    private var wallHorizontal = true
    private var hint: QuoridorAi.Move? = null
    private var aiGen = 0
    private var hintGen = 0
    private lateinit var view: QuoridorView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "quoridor"
    private val firstLabels = listOf("红方先走（下方）", "蓝方先走（上方）")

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
        findViewById<TextView>(R.id.tvTitle).text = "步步为营 Quoridor"
        tvStatus = findViewById(R.id.tvStatus)
        view = QuoridorView(this).also { it.flipped = cfg.flipped }
        findViewById<FrameLayout>(R.id.boardHost).addView(view)
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfig(true) }
        findViewById<TextView>(R.id.btnSettings).apply {
            visibility = View.VISIBLE
            setOnClickListener { showConfig(false) }
        }
        findViewById<TextView>(R.id.btnExtra).apply {
            visibility = View.VISIBLE
            setOnClickListener { toggleWallOrientation() }
        }
        bindUndoButton { onUndo() }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        if (!restoreState()) reset()
    }

    private fun exportSnapshot(): String = listOf(
        pawns.joinToString(","), walls.joinToString(","), turn.toString(),
        (if (over) 1 else 0).toString(), winner.toString(), (if (wallHorizontal) 1 else 0).toString(),
        hWalls.joinToString("") { if (it) "1" else "0" },
        vWalls.joinToString("") { if (it) "1" else "0" }
    ).joinToString("|")

    private fun persist() {
        if (!::view.isInitialized) return
        GameStore.put(this, "quoridor_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "quoridor_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 8)
        if (p.size < 8) return false
        val pn = p[0].split(",").map { it.toIntOrNull() ?: return false }
        val wl = p[1].split(",").map { it.toIntOrNull() ?: return false }
        if (pn.size != 2 || pn.any { it !in 0 until 81 } || pn[0] == pn[1]) return false
        if (wl.size != 2 || wl.any { it !in 0..10 }) return false
        val hs = p[6]; val vs = p[7]
        if (hs.length != 64 || vs.length != 64) return false
        val hv = BooleanArray(64) { hs[it] == '1' }
        val vv = BooleanArray(64) { vs[it] == '1' }
        for (i in 0 until 64) if (hv[i] && vv[i]) return false
        aiGen++; hintGen++
        pawns = pn.toIntArray(); walls = wl.toIntArray(); turn = p[2].toIntOrNull() ?: return false
        if (turn !in 1..2) return false
        hWalls = hv; vWalls = vv
        over = p[3] == "1"; winner = p[4].toIntOrNull() ?: 0
        wallHorizontal = p[5] == "1"
        hint = null
        if (QuoridorRules.bfsDist(pawns[0], 0, hWalls, vWalls) >= QuoridorRules.INF ||
            QuoridorRules.bfsDist(pawns[1], 8, hWalls, vWalls) >= QuoridorRules.INF) return false
        update()
        if (!over && !cfg.pvp && turn == 2) aiTurn()
        return true
    }

    override fun onPause() {
        super.onPause(); persist()
    }

    private fun showConfig(resetAfter: Boolean) {
        if (dialogs.isOpen) return
        OtherPlayPanels.show(dialogs, if (resetAfter) "步步为营 · 新局设置" else "步步为营 · 设置", cfg, firstLabels) {
            OtherPlayPanels.save(this, boardKey, cfg)
            view.flipped = cfg.flipped
            if (resetAfter) reset() else {
                aiGen++; hintGen++; hint = null
                if (!cfg.pvp && turn == 2 && !over) aiTurn() else update()
            }
        }
    }

    private fun reset() {
        aiGen++; hintGen++
        undo.clear()
        pawns = QuoridorRules.initialPawns()
        walls = QuoridorRules.initialWallsLeft()
        hWalls = BooleanArray(64); vWalls = BooleanArray(64)
        turn = if (cfg.secondFirst) 2 else 1
        over = false; winner = 0; hint = null; wallHorizontal = true
        update()
        if (!cfg.pvp && turn == 2) aiTurn()
    }

    private fun toggleWallOrientation() {
        wallHorizontal = !wallHorizontal
        hint = null
        Toast.makeText(this, "放墙方向：${if (wallHorizontal) "横墙（横跨两列）" else "竖墙（竖跨两行）"}", Toast.LENGTH_SHORT).show()
        update()
    }

    private fun clearHint() { hint = null; hintGen++ }

    private fun moveText(m: QuoridorAi.Move): String = if (m.isWall) {
        if (m.wallKind == QuoridorRules.H_KIND) {
            "在第 ${m.wr + 1} 行与第 ${m.wr + 2} 行之间，横跨第 ${m.wc + 1}～${m.wc + 2} 列放横墙"
        } else {
            "在第 ${m.wc + 1} 列与第 ${m.wc + 2} 列之间，竖跨第 ${m.wr + 1}～${m.wr + 2} 行放竖墙"
        }
    } else {
        "把棋子走到 第${m.to / 9 + 1}行 第${m.to % 9 + 1}列"
    }

    private fun onCellTap(idx: Int) {
        if (over || !isHumanTurn()) return
        val side = turn
        val legal = QuoridorRules.pawnMoves(pawns[side - 1], pawns[3 - side - 1], hWalls, vWalls)
        if (idx in legal) {
            clearHint()
            undo.record(exportSnapshot())
            pawns[side - 1] = idx
            afterMove(side)
        } else if (idx == pawns[side - 1]) {
            Toast.makeText(this, "点绿色圆点走子；放墙请点格线交点（先用「切换围栏」选方向）", Toast.LENGTH_LONG).show()
        }
    }

    private fun onWallTap(kind: Int, wr: Int, wc: Int) {
        if (over || !isHumanTurn()) return
        val side = turn
        val idx = wr * 8 + wc
        if (hWalls[idx] || vWalls[idx]) {
            Toast.makeText(this, "这个交点已经有围栏了", Toast.LENGTH_SHORT).show(); return
        }
        if (walls[side - 1] <= 0) {
            Toast.makeText(this, "${if (side == 1) "红方" else "蓝方"}围栏已用完", Toast.LENGTH_SHORT).show(); return
        }
        if (!QuoridorRules.canPlaceWall(kind, wr, wc, pawns, hWalls, vWalls, walls, side)) {
            Toast.makeText(this, "这里不能放：会挡死某方去路，或与已有围栏交叉；点「切换围栏」改方向", Toast.LENGTH_LONG).show(); return
        }
        clearHint()
        undo.record(exportSnapshot())
        QuoridorRules.applyWall(kind, wr, wc, hWalls, vWalls)
        walls[side - 1]--
        afterMove(side)
    }

    private fun onUndo() {
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        aiGen++; hintGen++
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun afterMove(side: Int) {
        if (QuoridorRules.hasWon(pawns, side)) {
            over = true; winner = side
        } else {
            turn = 3 - side
        }
        update()
        if (!over && !cfg.pvp && turn == 2) aiTurn()
    }

    private fun aiTurn() {
        if (over || cfg.pvp || turn != 2) return
        val gen = ++aiGen
        val snapPawns = pawns.copyOf(); val snapWalls = walls.copyOf()
        val snapH = hWalls.copyOf(); val snapV = vWalls.copyOf()
        val level = cfg.aiLevel
        val budget = when (level) { 0 -> 220L; 2 -> 900L; else -> 550L }
        update()
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) {
                QuoridorAi.bestMove(snapPawns, snapWalls, snapH, snapV, 2, level, budget)
            }
            if (gen != aiGen || over || turn != 2 || !pawns.contentEquals(snapPawns) ||
                !hWalls.contentEquals(snapH) || !vWalls.contentEquals(snapV)) return@launch
            if (mv == null) return@launch
            if (mv.isWall) {
                if (!QuoridorRules.canPlaceWall(mv.wallKind, mv.wr, mv.wc, pawns, hWalls, vWalls, walls, 2)) {
                    val fallback = QuoridorRules.pawnMoves(pawns[1], pawns[0], hWalls, vWalls).firstOrNull() ?: return@launch
                    pawns[1] = fallback
                } else {
                    QuoridorRules.applyWall(mv.wallKind, mv.wr, mv.wc, hWalls, vWalls)
                    walls[1]--
                }
            } else pawns[1] = mv.to
            afterMove(2)
        }
    }

    private fun onHint() {
        if (over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (!isHumanTurn()) { Toast.makeText(this, "电脑正在思考，请稍候", Toast.LENGTH_SHORT).show(); return }
        val side = turn
        val gen = ++hintGen
        val snapPawns = pawns.copyOf(); val snapWalls = walls.copyOf()
        val snapH = hWalls.copyOf(); val snapV = vWalls.copyOf()
        val (d, time) = OtherPlayPanels.hintBudget(cfg)
        lifecycleScope.launch {
            val mv = withContext(Dispatchers.Default) {
                QuoridorAi.bestMove(snapPawns, snapWalls, snapH, snapV, side, 1, time.coerceIn(300L, 900L))
            }
            if (gen != hintGen || over || turn != side || !pawns.contentEquals(snapPawns) ||
                !hWalls.contentEquals(snapH) || !vWalls.contentEquals(snapV)) return@launch
            if (mv == null) { Toast.makeText(this@QuoridorActivity, "当前没有合法走法", Toast.LENGTH_SHORT).show(); return@launch }
            hint = mv
            if (mv.isWall) wallHorizontal = mv.wallKind == QuoridorRules.H_KIND
            Toast.makeText(this@QuoridorActivity, "提示：${moveText(mv)}", Toast.LENGTH_LONG).show()
            update()
        }
    }

    private fun update() {
        view.setData(pawns, hWalls, vWalls, hint, wallHorizontal, showLegal = !over && isHumanTurn())
        val wallBtn = findViewById<TextView>(R.id.btnExtra)
        wallBtn.text = if (wallHorizontal) "横墙" else "竖墙"
        val wallInfo = "围栏 红${walls[0]} / 蓝${walls[1]}"
        val h = hint
        tvStatus.text = when {
            over && cfg.pvp -> "${if (winner == 1) "红方" else "蓝方"}到达底线，获胜！"
            over -> if (winner == 1) "你到达底线，赢了！" else "电脑先到你的底线，电脑获胜"
            h != null -> "提示：${moveText(h)}"
            cfg.pvp -> "${if (turn == 1) "红方" else "蓝方"}回合 · $wallInfo"
            turn == 1 -> "你的回合 · $wallInfo · 当前放${if (wallHorizontal) "横墙" else "竖墙"}"
            else -> "电脑思考中… · $wallInfo"
        }
        persist()
    }

    private inner class QuoridorView(c: Context) : View(c) {
        private var pn = QuoridorRules.initialPawns()
        private var hw = BooleanArray(64)
        private var vw = BooleanArray(64)
        private var hintMove: QuoridorAi.Move? = null
        private var horizontal = true
        private var legal = emptyList<Int>()
        private var showLegal = false
        var flipped = false
        private var ox = 0f; private var oy = 0f; private var cell = 0f
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 24f }

        fun setData(pawns: IntArray, h: BooleanArray, v: BooleanArray, hint: QuoridorAi.Move?, wallHorizontal: Boolean, showLegal: Boolean) {
            pn = pawns.copyOf(); hw = h.copyOf(); vw = v.copyOf(); hintMove = hint; horizontal = wallHorizontal
            this.showLegal = showLegal
            legal = if (showLegal) QuoridorRules.pawnMoves(pn[0], pn[1], hw, vw) else emptyList()
            invalidate()
        }

        private fun cellX(c: Int) = ox + (c + 0.5f) * cell
        private fun cellY(r: Int) = oy + (r + 0.5f) * cell
        private fun wallX(c: Int) = ox + (c + 1f) * cell
        private fun wallY(r: Int) = oy + (r + 1f) * cell

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat(); val hgt = height.toFloat()
            cell = minOf(w, hgt) * 0.90f / 9f
            ox = (w - cell * 9f) / 2f; oy = (hgt - cell * 9f) / 2f
            canvas.save()
            if (flipped) { canvas.translate(w, hgt); canvas.rotate(180f) }
            // 棋盘底
            fill.style = Paint.Style.FILL; fill.color = Color.parseColor("#4E342E")
            canvas.drawRoundRect(RectF(ox - cell * 0.10f, oy - cell * 0.10f, ox + cell * 9.1f, oy + cell * 9.1f), cell * 0.18f, cell * 0.18f, fill)
            fill.color = Color.parseColor("#E8CF9E")
            canvas.drawRect(ox, oy, ox + cell * 9f, oy + cell * 9f, fill)
            // 上下目标边界：上蓝、下红
            fill.color = Color.parseColor("#1565C0"); canvas.drawRect(ox, oy - cell * 0.08f, ox + cell * 9f, oy, fill)
            fill.color = Color.parseColor("#C62828"); canvas.drawRect(ox, oy + cell * 9f, ox + cell * 9f, oy + cell * 9.08f, fill)
            // 格线
            line.color = Color.parseColor("#795548"); line.strokeWidth = cell * 0.035f
            for (i in 0..9) {
                canvas.drawLine(ox + i * cell, oy, ox + i * cell, oy + cell * 9f, line)
                canvas.drawLine(ox, oy + i * cell, ox + cell * 9f, oy + i * cell, line)
            }
            // 围栏：粗木条
            line.color = Color.parseColor("#3E2723"); line.strokeWidth = cell * 0.18f
            for (r in 0 until 8) for (c in 0 until 8) {
                val idx = r * 8 + c
                if (hw[idx]) canvas.drawLine(ox + c * cell, wallY(r), ox + (c + 2) * cell, wallY(r), line)
                if (vw[idx]) canvas.drawLine(wallX(c), oy + r * cell, wallX(c), oy + (r + 2) * cell, line)
            }
            // 可走点
            if (showLegal) for (idx in legal) {
                val cx = cellX(idx % 9); val cy = cellY(idx / 9)
                fill.color = Color.parseColor("#8814B866")
                canvas.drawCircle(cx, cy, cell * 0.20f, fill)
            }
            // 提示
            hintMove?.let { m ->
                if (m.isWall) {
                    line.color = Color.parseColor("#FFFF6D00"); line.strokeWidth = cell * 0.13f
                    if (m.wallKind == QuoridorRules.H_KIND) canvas.drawLine(ox + m.wc * cell, wallY(m.wr), ox + (m.wc + 2) * cell, wallY(m.wr), line)
                    else canvas.drawLine(wallX(m.wc), oy + m.wr * cell, wallX(m.wc), oy + (m.wr + 2) * cell, line)
                } else if (m.to in 0 until 81) {
                    val cx = cellX(m.to % 9); val cy = cellY(m.to / 9)
                    line.color = Color.parseColor("#FFFF6D00"); line.strokeWidth = cell * 0.08f
                    canvas.drawCircle(cx, cy, cell * 0.36f, line)
                }
            }
            // 棋子
            for (i in 0..1) {
                val cx = cellX(pn[i] % 9); val cy = cellY(pn[i] / 9)
                fill.color = Color.parseColor("#55000000")
                canvas.drawCircle(cx + cell * 0.05f, cy + cell * 0.07f, cell * 0.36f, fill)
                fill.color = if (i == 0) Color.parseColor("#C62828") else Color.parseColor("#1565C0")
                canvas.drawCircle(cx, cy, cell * 0.35f, fill)
                line.color = Color.parseColor("#FFF8E1"); line.strokeWidth = cell * 0.055f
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
            val c = ((tx - ox) / cell).toInt()
            val r = ((ty - oy) / cell).toInt()
            // 最近格子中心
            var cellDist = Float.MAX_VALUE; var cellIdx = -1
            for (rr in 0 until 9) for (cc in 0 until 9) {
                val d = (tx - cellX(cc)) * (tx - cellX(cc)) + (ty - cellY(rr)) * (ty - cellY(rr))
                if (d < cellDist) { cellDist = d; cellIdx = rr * 9 + cc }
            }
            // 最近围栏交点（8×8 个交点，每个交点可放横或竖）
            var wallDist = Float.MAX_VALUE; var wrBest = -1; var wcBest = -1
            for (rr in 0 until 8) for (cc in 0 until 8) {
                val d = (tx - wallX(cc)) * (tx - wallX(cc)) + (ty - wallY(rr)) * (ty - wallY(rr))
                if (d < wallDist) { wallDist = d; wrBest = rr; wcBest = cc }
            }
            val threshold = (cell * 0.62f) * (cell * 0.62f)
            if (wallDist < cellDist && wallDist <= threshold && wrBest >= 0) {
                onWallTap(if (horizontal) QuoridorRules.H_KIND else QuoridorRules.V_KIND, wrBest, wcBest)
            } else if (cellIdx >= 0 && cellDist <= threshold) {
                onCellTap(cellIdx)
            }
            return true
        }
    }
}