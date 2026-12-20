package com.example.xiangqi.games.other

import android.os.Bundle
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** 昆虫棋 Hive（本地 AI）：标准 11 子（蜂后/蜘蛛/甲虫/蚱蜢/蚂蚁），围死对方蜂后胜。 */
class HiveActivity : AppCompatActivity() {
    companion object {
        fun start(c: android.content.Context) = c.startActivity(android.content.Intent(c, HiveActivity::class.java))
    }

    private var state = HiveRules.initial()
    private var selectedReserve = -1
    private var selectedBoard = -1
    private var highlights: Set<Hex> = emptySet()
    private var lastNote = ""
    private var aiGen = 0
    private var hintGen = 0
    private var aiRunning = false
    private lateinit var view: HiveBoardView
    private lateinit var tvStatus: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "hive"
    private val firstLabels = listOf("浅色方先手（第1手落在原点）", "深色方先手")

    private fun isHumanTurn(): Boolean = cfg.pvp || state.turn == 0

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
        findViewById<TextView>(R.id.tvTitle).text = "昆虫棋 Hive"
        tvStatus = findViewById(R.id.tvStatus)
        view = HiveBoardView(this).apply {
            onReserveTap = { id -> onReserveTap(id) }
            onCellTap = { cell -> onCellTap(cell) }
        }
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

    override fun onPause() {
        super.onPause(); persist()
    }

    private fun showConfig(resetAfter: Boolean) {
        if (dialogs.isOpen) return
        OtherPlayPanels.show(dialogs, if (resetAfter) "昆虫棋 · 新局设置" else "昆虫棋 · 设置", cfg, firstLabels, showFlip = false) {
            OtherPlayPanels.save(this, boardKey, cfg)
            if (resetAfter) reset()
            else {
                aiGen++; hintGen++; aiRunning = false; clearSel()
                update()
                if (!state.over && !cfg.pvp && state.turn == 1) aiTurn()
            }
        }
    }

    private fun clearSel() {
        selectedReserve = -1; selectedBoard = -1; highlights = emptySet()
    }

    private fun reset() {
        aiGen++; hintGen++
        aiRunning = false
        undo.clear()
        state = HiveRules.initial(if (cfg.secondFirst) 1 else 0)
        clearSel(); lastNote = ""
        update()
        if (!cfg.pvp && state.turn == 1) aiTurn()
    }

    private fun stateSignature(): String {
        val sb = StringBuilder()
        for ((k, st) in state.cells) { sb.append(k).append(':'); for (p in st) sb.append(p).append(','); sb.append(';') }
        sb.append('|').append(state.turn).append('|').append(state.over)
        return sb.toString()
    }

    private fun exportSnapshot(): String {
        val cellsStr = state.cells.entries.joinToString(";") { (k, ids) ->
            "${Hex.qOf(k)},${Hex.rOf(k)}:" + ids.joinToString(",")
        }
        val repStr = state.repCounts.entries.joinToString(";") { "${it.key}:${it.value}" }
        return "$cellsStr|${state.turn}|${if (state.over) 1 else 0}|${state.winner}|$repStr"
    }

    private fun persist() {
        if (!::view.isInitialized) return
        GameStore.put(this, "hive_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "hive_state")): Boolean {
        if (raw == null) return false
        val p = raw.split("|", limit = 5)
        if (p.size < 4) return false
        val newState = HiveState()
        val seen = BooleanArray(22)
        if (p[0].isNotEmpty()) {
            for (part in p[0].split(";")) {
                if (part.isEmpty()) continue
                val seg = part.split(":", limit = 2)
                if (seg.size < 2) return false
                val qr = seg[0].split(",")
                if (qr.size != 2) return false
                val q = qr[0].toIntOrNull() ?: return false
                val r = qr[1].toIntOrNull() ?: return false
                if (q !in -60..60 || r !in -60..60) return false
                val ids = seg[1].split(",").map { it.toIntOrNull() ?: return false }
                if (ids.isEmpty()) return false
                val stack = ArrayList<Int>()
                for (id in ids) {
                    if (id !in 0..21 || seen[id]) return false
                    seen[id] = true
                    stack.add(id)
                    newState.pos[id] = Hex(q, r)
                    newState.placedCount[HiveRules.ownerOf(id)]++
                }
                val key = Hex.key(q, r)
                if (newState.cells.containsKey(key)) return false
                newState.cells[key] = stack
            }
        }
        val t = p[1].toIntOrNull() ?: return false
        if (t != 0 && t != 1) return false
        val over = p[2] == "1"
        val w = p[3].toIntOrNull() ?: return false
        if (w !in -1..1) return false
        if (over && w !in -1..1) return false
        if (!over && w != -1) return false
        newState.turn = t
        val repPart = p.getOrNull(4).orEmpty()
        if (repPart.isNotEmpty()) {
            for (part in repPart.split(";")) {
                if (part.isEmpty()) continue
                val seg = part.split(":", limit = 2)
                if (seg.size != 2) return false
                val key = seg[0].toLongOrNull() ?: return false
                val cnt = seg[1].toIntOrNull() ?: return false
                if (cnt !in 1..60) return false
                newState.repCounts[key] = cnt
            }
        }
        val curKey = HiveRules.positionKey(newState)
        if (newState.repCounts.isEmpty() || !newState.repCounts.containsKey(curKey)) {
            HiveRules.resetRepetition(newState)
        } else if (over && w == -1 && (newState.repCounts[curKey] ?: 0) < 3) {
            return false
        }
        aiGen++; hintGen++
        aiRunning = false
        state = newState
        state.over = over; state.winner = w
        clearSel(); lastNote = ""
        update()
        if (!state.over && !cfg.pvp && state.turn == 1) aiTurn()
        return true
    }

    private fun update() {
        view.update(state, selectedReserve, selectedBoard, highlights)
        updateStatus()
        persist()
    }

    private fun updateViewOnly() {
        view.update(state, selectedReserve, selectedBoard, highlights)
        updateStatus()
    }

    private fun describeMove(m: HiveMove): String =
        if (m.place) "放${HiveRules.pieceName(m.pieceId)}" else "移动${HiveRules.pieceName(m.pieceId)}"

    private fun updateStatus() {
        tvStatus.text = when {
            state.over && state.winner == -1 -> "平局（三次重复局面）"
            state.over && state.winner == 0 -> if (HiveRules.isQueenSurrounded(state, 1)) "你赢了！电脑的蜂后被围住了" else "你赢了！电脑无子可走"
            state.over && state.winner == 1 -> if (HiveRules.isQueenSurrounded(state, 0)) (if (cfg.pvp) "深色方获胜：浅色方蜂后被围住" else "电脑赢了：你的蜂后被围住了") else (if (cfg.pvp) "深色方获胜：浅色方无子可走" else "电脑赢了：你无子可走")
            state.over -> "平局"
            !isHumanTurn() -> "电脑思考中…" + if (lastNote.isNotEmpty()) " · 上次：$lastNote" else ""
            else -> {
                val seat = state.turn
                val who = when {
                    cfg.pvp -> if (seat == 0) "浅色方回合" else "深色方回合"
                    else -> "轮到你（浅色方）"
                }
                val sel = when {
                    selectedReserve >= 0 -> " · 已选待放：${HiveRules.pieceName(selectedReserve)}（点高亮格落下）"
                    selectedBoard >= 0 -> " · 已选棋子：${HiveRules.pieceName(selectedBoard)}（点高亮格移动）"
                    !HiveRules.queenOnBoard(state, seat) -> " · 点底部棋子放上场（第4手前必须放蜂后）"
                    else -> " · 点底部棋子放子，或点自己棋子移动"
                }
                val note = if (lastNote.isNotEmpty()) " · 上次：$lastNote" else ""
                "$who$sel$note"
            }
        }
    }

    private fun onReserveTap(id: Int) {
        if (state.over) return
        if (!isHumanTurn()) { Toast.makeText(this, "电脑思考中，请稍候", Toast.LENGTH_SHORT).show(); return }
        val seat = state.turn
        if (HiveRules.ownerOf(id) != seat) return
        if (state.pos[id] != null) return
        hintGen++
        if (selectedReserve == id) { clearSel(); updateViewOnly(); return }
        val all = HiveRules.legalMoves(state)
        val pieceMoves = all.filter { it.place && it.pieceId == id }
        if (pieceMoves.isEmpty()) {
            val queen = HiveRules.queenId(seat)
            val placed = state.placedCount[seat]
            val msg = when {
                !HiveRules.queenOnBoard(state, seat) && placed >= 3 && id != queen ->
                    "这是你的第4手，必须先放蜂后「后」"
                !HiveRules.queenOnBoard(state, seat) && id != queen ->
                    "现在放不了${HiveRules.pieceName(id)}，可以先放蜂后「后」"
                else -> "${HiveRules.pieceName(id)} 暂时没有可放的位置"
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show(); return
        }
        selectedReserve = id; selectedBoard = -1
        highlights = pieceMoves.map { it.to }.toSet()
        updateViewOnly()
    }

    private fun onCellTap(cell: Hex) {
        if (state.over) return
        if (!isHumanTurn()) { Toast.makeText(this, "电脑思考中，请稍候", Toast.LENGTH_SHORT).show(); return }
        hintGen++
        val seat = state.turn
        val all = HiveRules.legalMoves(state)
        val chosen = when {
            selectedReserve >= 0 -> all.firstOrNull { it.place && it.pieceId == selectedReserve && it.to == cell }
            selectedBoard >= 0 -> all.firstOrNull { !it.place && it.pieceId == selectedBoard && it.to == cell }
            else -> null
        }
        if (chosen != null) {
            undo.record(exportSnapshot())
            doMove(chosen)
            return
        }
        // 点自己的顶层棋子：选中 / 取消
        val top = state.topAt(cell)
        if (top != null && HiveRules.ownerOf(top) == seat) {
            if (selectedBoard == top) { clearSel(); updateViewOnly(); return }
            if (!HiveRules.queenOnBoard(state, seat)) {
                Toast.makeText(this, "先把蜂后「后」放到棋盘上，才能移动棋子", Toast.LENGTH_LONG).show(); return
            }
            val pieceMoves = all.filter { !it.place && it.pieceId == top }
            if (pieceMoves.isEmpty()) {
                Toast.makeText(this, "这枚${HiveRules.pieceName(top)}现在没有可走的位置", Toast.LENGTH_SHORT).show(); return
            }
            selectedBoard = top; selectedReserve = -1
            highlights = pieceMoves.map { it.to }.toSet()
            updateViewOnly()
            return
        }
        // 点空处：取消选择
        if (selectedReserve >= 0 || selectedBoard >= 0) { clearSel(); updateViewOnly() }
    }

    private fun onUndo() {
        if (selectedReserve >= 0 || selectedBoard >= 0) {
            clearSel(); hintGen++
            Toast.makeText(this, "已取消当前选择", Toast.LENGTH_SHORT).show()
            updateViewOnly()
            return
        }
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        aiGen++; hintGen++
        if (!restoreState(snap)) toastUndoEmpty()
    }

    private fun doMove(m: HiveMove) {
        aiGen++; hintGen++
        clearSel()
        if (!HiveRules.makeMove(state, m)) { update(); return }
        // 标准规则：轮到对手时无任何合法着法，对手判负
        if (!state.over && HiveRules.legalMoves(state).isEmpty()) {
            state.over = true; state.winner = 1 - state.turn
        }
        val moverSeat = 1 - state.turn
        val mover = when {
            cfg.pvp -> if (moverSeat == 0) "浅色方" else "深色方"
            moverSeat == 0 -> "你"
            else -> "电脑"
        }
        val base = mover + describeMove(m)
        lastNote = when {
            state.over && state.winner == -1 -> "$base，三次重复局面判和"
            state.over && state.winner == moverSeat && !HiveRules.isQueenSurrounded(state, 1 - moverSeat) -> "$base，对方无子可走！"
            else -> base
        }
        update()
        if (!state.over && !cfg.pvp && state.turn == 1) aiTurn()
    }

    private fun aiTurn() {
        if (state.over || cfg.pvp || state.turn != 1 || aiRunning) return
        aiRunning = true
        val g = ++aiGen
        val snap = state.copy()
        val level = cfg.aiLevel
        val rng = Random(g.toLong() * 97L + 13L)
        updateStatus()
        lifecycleScope.launch {
            try {
                val budget = when (level) { 0 -> 240L; 2 -> 1050L; else -> 620L }
                val move = withContext(Dispatchers.Default) { HiveAi.bestMove(snap, level, rng, budget) }
                delay(300L)
                if (g != aiGen || state.over || state.turn != 1) return@launch
                if (move == null) {
                    state.over = true; state.winner = 0
                    lastNote = "电脑无子可走"
                } else {
                    HiveRules.makeMove(state, move)
                    if (!state.over && HiveRules.legalMoves(state).isEmpty()) {
                        state.over = true; state.winner = 1
                    }
                    val reason = when {
                        !state.over -> ""
                        state.winner == -1 -> "，三次重复局面判和"
                        state.winner == 0 -> if (HiveRules.isQueenSurrounded(state, 1)) "，电脑蜂后被围住！" else "，电脑无子可走！"
                        HiveRules.isQueenSurrounded(state, 0) -> "，围死了你的蜂后！"
                        else -> "，你无子可走！"
                    }
                    lastNote = "电脑" + describeMove(move) + reason
                }
                update()
            } finally {
                if (g == aiGen) {
                    aiRunning = false
                    updateStatus()
                }
            }
        }
    }

    private fun onHint() {
        if (state.over) { Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show(); return }
        if (!isHumanTurn()) { Toast.makeText(this, "电脑正在思考，请稍候", Toast.LENGTH_SHORT).show(); return }
        val hg = ++hintGen
        val seat = state.turn
        val snap = state.copy()
        val sig = stateSignature()
        val hintLevel = if (cfg.hintLevel <= 0) 1 else cfg.hintLevel
        lifecycleScope.launch {
            val move = withContext(Dispatchers.Default) { HiveAi.bestMove(snap, hintLevel, Random(hg.toLong() * 17L + 5L), 600L) }
            if (hg != hintGen || state.over || state.turn != seat || stateSignature() != sig) return@launch
            if (move == null) {
                Toast.makeText(this@HiveActivity, "提示：当前没有可走的着法", Toast.LENGTH_LONG).show(); return@launch
            }
            if (move.place) {
                selectedReserve = move.pieceId; selectedBoard = -1
                Toast.makeText(this@HiveActivity, "提示：把「${HiveRules.pieceName(move.pieceId)}」放到高亮格", Toast.LENGTH_LONG).show()
            } else {
                selectedBoard = move.pieceId; selectedReserve = -1
                Toast.makeText(this@HiveActivity, "提示：把「${HiveRules.pieceName(move.pieceId)}」移到高亮格", Toast.LENGTH_LONG).show()
            }
            highlights = setOf(move.to)
            updateViewOnly()
        }
    }
}