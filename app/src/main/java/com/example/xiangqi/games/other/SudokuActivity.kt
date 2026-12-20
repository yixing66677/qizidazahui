package com.example.xiangqi.games.other

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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

/** 数独：本地生成唯一解题目，内置 MRV 求解器负责提示，支持候选数自动标记与冲突检查。 */
class SudokuActivity : AppCompatActivity() {
    companion object {
        fun start(c: Context) = c.startActivity(Intent(c, SudokuActivity::class.java))
    }

    private var difficulty = 1
    private var given = BooleanArray(81)
    private var solution = IntArray(81)
    private var board = IntArray(81)
    private var selected = -1
    private var hintCell = -1
    private var hintValue = 0
    private var checkedBad = BooleanArray(81)
    private var over = false
    private var generating = false
    private var gen = 0
    private val history = ArrayList<Pair<Int, Int>>()
    private lateinit var view: SudokuView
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
        findViewById<TextView>(R.id.tvTitle).text = "数独"
        tvStatus = findViewById(R.id.tvStatus)
        view = SudokuView(this)
        val host = findViewById<FrameLayout>(R.id.boardHost)
        val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        holder.addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        val pad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun addPadRow(nums: List<String>) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (t in nums) {
                val b = nicheSmallButton(this, t, 18f) {
                    if (t == "擦") inputNumber(0) else inputNumber(t.toInt())
                }
                row.addView(b, nicheButtonParams(1f, 2))
            }
            pad.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        addPadRow(listOf("1", "2", "3", "4", "5"))
        addPadRow(listOf("6", "7", "8", "9", "擦"))
        val opRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        opRow.addView(nicheSmallButton(this, "撤销", 16f) { undo() }, nicheButtonParams(1f, 2))
        opRow.addView(nicheSmallButton(this, "清空", 16f) { clearAllInput() }, nicheButtonParams(1f, 2))
        pad.addView(opRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        holder.addView(pad, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        host.addView(holder)

        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfig() }
        findViewById<TextView>(R.id.btnSettings).apply {
            visibility = View.VISIBLE
            setOnClickListener { showConfig() }
        }
        findViewById<TextView>(R.id.btnExtra).apply {
            visibility = View.VISIBLE
            text = "检查"
            setOnClickListener { checkBoard() }
        }
        bindUndoButton { undo() }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        if (!restoreState()) newPuzzle()
    }

    private fun loadDifficulty() {
        difficulty = getSharedPreferences("sudoku_settings", MODE_PRIVATE).getInt("difficulty", 1).coerceIn(0, 2)
    }

    private fun saveDifficulty() {
        getSharedPreferences("sudoku_settings", MODE_PRIVATE).edit().putInt("difficulty", difficulty).apply()
    }

    private fun showConfig() {
        if (generating || dialogs.isOpen) return
        val rows = listOf(OptionRow("难度", listOf("入门（多提示）", "标准", "大师（少提示）"), difficulty))
        dialogs.showOptionPanel("数独 · 新局设置", rows) { sel ->
            difficulty = sel[0].index.coerceIn(0, 2)
            saveDifficulty()
            newPuzzle()
        }
    }

    private fun newPuzzle() {
        gen++
        val myGen = gen
        history.clear()
        generating = true
        over = false
        selected = -1; hintCell = -1; hintValue = 0; checkedBad = BooleanArray(81)
        view.setBoard(IntArray(81), BooleanArray(81), -1, 0, checkedBad)
        tvStatus.text = "正在生成唯一解数独…"
        val diff = difficulty
        lifecycleScope.launch {
            val p = withContext(Dispatchers.Default) { SudokuLogic.generate(diff) }
            if (myGen != gen) return@launch
            given = p.given; solution = p.solution; board = p.puzzle.copyOf()
            generating = false
            update()
        }
    }

    private fun persist() {
        if (generating || solution.size != 81) return
        val text = listOf(
            difficulty, if (over) 1 else 0,
            given.joinToString("") { if (it) "1" else "0" },
            solution.joinToString(""),
            board.joinToString(""),
            if (history.isEmpty()) "-" else history.joinToString(";") { "${it.first}:${it.second}" }
        ).joinToString("|")
        GameStore.put(this, "sudoku_state", text)
    }

    private fun restoreState(): Boolean {
        loadDifficulty()
        val p = GameStore.get(this, "sudoku_state")?.split("|", limit = 6) ?: return false
        if (p.size < 5) return false
        val d = p[0].toIntOrNull() ?: return false
        // 存档格式：难度|是否完成|题目掩码|终盘|当前盘面|撤销记录
        val overFlag = p[1] == "1"
        val gs = p[2]; val ss = p[3]; val bs = p[4]
        if (gs.length != 81 || ss.length != 81 || bs.length != 81) return false
        val sol = IntArray(81) { ss[it] - '0' }
        val b = IntArray(81) { bs[it] - '0' }
        if (sol.any { it !in 1..9 } || b.any { it !in 0..9 }) return false
        if (gs.any { it != '0' && it != '1' }) return false
        val giv = BooleanArray(81) { gs[it] == '1' }
        // 题目格必须非空且与终盘一致，防止损坏的存档把错误题目读进来
        for (i in 0..80) if (giv[i] && (b[i] == 0 || b[i] != sol[i])) return false
        difficulty = d.coerceIn(0, 2); over = overFlag
        given = giv
        solution = sol; board = b
        history.clear()
        if (p.size >= 6 && p[5] != "-" && p[5].isNotEmpty()) {
            for (part in p[5].split(";")) {
                val kv = part.split(":")
                if (kv.size != 2) return false
                val idx = kv[0].toIntOrNull() ?: return false
                val old = kv[1].toIntOrNull() ?: return false
                if (idx !in 0..80 || giv[idx] || old !in 0..9) return false
                if (history.size >= 500) return false
                history.add(idx to old)
            }
        }
        if (board.none { it == 0 } && board.contentEquals(solution)) over = true
        selected = -1; hintCell = -1; hintValue = 0; checkedBad = BooleanArray(81)
        update()
        return true
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun inputNumber(num: Int) {
        if (generating || over) return
        val idx = selected
        if (idx < 0) { Toast.makeText(this, "先点一个空格", Toast.LENGTH_SHORT).show(); return }
        if (given[idx]) { Toast.makeText(this, "题目数字不能改", Toast.LENGTH_SHORT).show(); return }
        if (board[idx] == num) return
        history.add(idx to board[idx])
        if (history.size > 500) history.removeAt(0)
        board[idx] = num
        hintCell = -1; hintValue = 0; checkedBad = BooleanArray(81)
        if (num == 0) { update(); return }
        if (board.none { it == 0 }) {
            if (board.contentEquals(solution)) {
                over = true
            } else {
                Toast.makeText(this, "填满了，但还有错误，点「检查」看红格", Toast.LENGTH_LONG).show()
            }
        }
        update()
    }

    private fun undo() {
        if (generating) return
        if (history.isEmpty()) { Toast.makeText(this, "没有可撤销的步数", Toast.LENGTH_SHORT).show(); return }
        val (idx, old) = history.removeAt(history.size - 1)
        if (!given[idx]) board[idx] = old
        selected = idx; over = false; hintCell = -1; hintValue = 0; checkedBad = BooleanArray(81)
        update()
    }

    private fun clearAllInput() {
        if (generating || over) return
        var changed = false
        for (i in 0..80) {
            if (!given[i] && board[i] != 0) {
                history.add(i to board[i])
                board[i] = 0
                changed = true
            }
        }
        if (!changed) return
        hintCell = -1; hintValue = 0; checkedBad = BooleanArray(81)
        Toast.makeText(this, "已清空所有填写数字", Toast.LENGTH_SHORT).show()
        update()
    }

    private fun checkBoard() {
        if (generating) return
        val empty = board.count { it == 0 }
        val bad = BooleanArray(81)
        for (i in 0..80) if (board[i] != 0 && board[i] != solution[i]) bad[i] = true
        checkedBad = bad
        val wrong = bad.count { it }
        hintCell = -1; hintValue = 0
        val msg = when {
            wrong == 0 && empty == 0 -> "全部正确，恭喜完成！"
            wrong == 0 -> "目前填写全部正确，还剩 $empty 格"
            else -> "还有 $empty 格空白，$wrong 格填错（红色标出）"
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        update()
    }

    private fun onHint() {
        if (generating) { Toast.makeText(this, "题目还在生成，请稍候", Toast.LENGTH_SHORT).show(); return }
        if (over) { Toast.makeText(this, "本局已完成，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        val h = SudokuLogic.logicHint(board, given, solution)
        if (h == null) {
            over = board.contentEquals(solution)
            Toast.makeText(this, if (over) "已经全部正确完成！" else "没有可提示的空格", Toast.LENGTH_SHORT).show()
            update(); return
        }
        selected = h.index
        checkedBad = BooleanArray(81)
        if (h.wrong) {
            checkedBad[h.index] = true
            hintCell = h.index; hintValue = h.value
            val msg = "提示：第${h.index / 9 + 1}行第${h.index % 9 + 1}列填错了，应擦掉改为 ${h.value}"
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        } else {
            hintCell = h.index; hintValue = h.value
            val msg = "提示：第${h.index / 9 + 1}行第${h.index % 9 + 1}列应填 ${h.value}"
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        }
        update()
    }

    private fun update() {
        if (generating) { tvStatus.text = "正在生成唯一解数独…"; view.invalidate(); return }
        val conflicts = SudokuLogic.conflicts(board)
        view.setBoard(board, given, selected, hintValue, conflicts = conflicts, hintCell = hintCell,
            checkedBad = checkedBad, over = over)
        tvStatus.text = when {
            over -> "完成！全部 81 格正确，点「新局」再来一局"
            hintCell >= 0 && hintValue > 0 -> "提示：第${hintCell / 9 + 1}行第${hintCell % 9 + 1}列 → ${hintValue}"
            else -> {
                val base = "点格子后用下方数字键填写 · 剩余 ${board.count { it == 0 }} 格"
                if (selected in 0..80 && board[selected] == 0) {
                    val cs = SudokuLogic.candidateList(board, selected)
                    base + if (cs.isEmpty()) " · 选中格暂无可填数" else " · 候选：${cs.joinToString(" ")}"
                } else base
            }
        }
        persist()
    }

    private inner class SudokuView(c: Context) : View(c) {
        private var b = IntArray(81)
        private var g = BooleanArray(81)
        private var conflict = BooleanArray(81)
        private var bad = BooleanArray(81)
        private var sel = -1
        private var hintIdx = -1
        private var hintVal = 0
        private var finished = false
        private var ox = 0f; private var oy = 0f; private var cell = 0f
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }

        fun setBoard(
            board: IntArray, given: BooleanArray, selected: Int, hintValue: Int,
            conflicts: BooleanArray = BooleanArray(81), hintCell: Int = -1,
            checkedBad: BooleanArray = BooleanArray(81), over: Boolean = false
        ) {
            b = board.copyOf(); g = given.copyOf(); sel = selected; hintVal = hintValue; hintIdx = hintCell
            conflict = conflicts.copyOf(); bad = checkedBad.copyOf(); finished = over
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val side = minOf(width, height).toFloat() * 0.96f
            cell = side / 9f
            ox = (width - side) / 2f; oy = (height - side) / 2f
            fill.style = Paint.Style.FILL; fill.color = Color.parseColor("#FFF8E7")
            canvas.drawRect(ox, oy, ox + side, oy + side, fill)
            for (i in 0..80) {
                val r = i / 9; val c = i % 9
                val left = ox + c * cell; val top = oy + r * cell
                val v = b[i]
                if (i == sel) { fill.color = Color.parseColor("#FFE082"); canvas.drawRect(left, top, left + cell, top + cell, fill) }
                else if (hintIdx == i) { fill.color = Color.parseColor("#FFCC80"); canvas.drawRect(left, top, left + cell, top + cell, fill) }
                else if (v != 0 && sel >= 0 && b[sel] == v && b[sel] != 0) {
                    fill.color = Color.parseColor("#E3F2FD"); canvas.drawRect(left, top, left + cell, top + cell, fill)
                } else if (sel >= 0 && i != sel) {
                    val sr = sel / 9; val sc = sel % 9
                    if (r == sr || c == sc || (r / 3 == sr / 3 && c / 3 == sc / 3)) {
                        fill.color = Color.parseColor("#22FFF59D"); canvas.drawRect(left, top, left + cell, top + cell, fill)
                    }
                }
                if (finished) { fill.color = Color.parseColor("#334CAF50"); canvas.drawRect(left, top, left + cell, top + cell, fill) }
            }
            // 细格线
            line.color = Color.parseColor("#90A4AE"); line.strokeWidth = 1f
            for (k in 0..9) {
                canvas.drawLine(ox + k * cell, oy, ox + k * cell, oy + side, line)
                canvas.drawLine(ox, oy + k * cell, ox + side, oy + k * cell, line)
            }
            line.color = Color.parseColor("#37474F"); line.strokeWidth = cell * 0.055f
            for (k in 0..3) {
                canvas.drawLine(ox + k * 3 * cell, oy, ox + k * 3 * cell, oy + side, line)
                canvas.drawLine(ox, oy + k * 3 * cell, ox + side, oy + k * 3 * cell, line)
            }
            text.textSize = cell * 0.6f
            for (i in 0..80) {
                val v = b[i]
                if (v == 0) continue
                val r = i / 9; val c = i % 9
                text.color = when {
                    conflict[i] || bad[i] -> Color.parseColor("#D32F2F")
                    g[i] -> Color.parseColor("#263238")
                    else -> Color.parseColor("#1565C0")
                }
                val baseline = oy + r * cell + cell / 2f - (text.descent() + text.ascent()) / 2f
                canvas.drawText(v.toString(), ox + c * cell + cell / 2f, baseline, text)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN && cell > 0f && !generating) {
                val c = ((event.x - ox) / cell).toInt()
                val r = ((event.y - oy) / cell).toInt()
                if (c in 0..8 && r in 0..8) {
                    selected = r * 9 + c
                    hintCell = -1; hintValue = 0; checkedBad = BooleanArray(81)
                    update()
                }
            }
            return true
        }
    }
}