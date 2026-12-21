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
import com.example.xiangqi.OptionRow
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.i18n.I18n
import com.example.xiangqi.i18n.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * 大陆军棋（二人陆战棋）三种玩法：
 *  - 明棋：双方 25 子按官方限制布阵后全部明置对弈；
 *  - 暗棋：双方各自布阵，己方棋子明置、对方棋子暗置；碰子由系统裁判并亮明存活子；
 *          司令阵亡后该方军旗亮出；
 *  - 翻棋（翻翻棋）：50 子混洗后全部背面朝上摆在行营以外的 50 个点位；首翻定色；
 *          每回合翻一枚暗子，或走一枚己方已经翻开的明子；只能攻击明子；
 *          大本营为普通点；对方 3 颗地雷全部清除后才能扛旗；连续 60 步无翻棋无交战判和棋。
 */
class JunqiActivity : AppCompatActivity() {
    companion object {
        fun start(c: Context) = c.startActivity(Intent(c, JunqiActivity::class.java))
        private const val N = JunqiRules.N
        private const val COLS = JunqiRules.COLS
        private const val ROWS = JunqiRules.ROWS
        private const val FLIP_DRAW_PLIES = 60
        private const val PREFS = "junqi_mode_prefs"
        private const val SNAP_VERSION = "JQ2"
    }

    private enum class Mode(val label: String, val title: String) {
        REVEALED("明棋", "军棋 · 明棋"),
        HIDDEN("暗棋", "军棋 · 暗棋（布阵暗置）"),
        FLIP("翻棋", "军棋 · 翻棋（翻翻棋）")
    }

    private val names = arrayOf(
        "", "工兵", "排长", "连长", "营长", "团长", "旅长", "师长", "军长", "司令", "炸弹", "地雷", "军旗"
    )
    /** 英文模式下棋盘格内使用的紧凑棋子缩写。 */
    private val namesEn = arrayOf(
        "", "ENG", "PLT", "CO", "BN", "RGT", "BDE", "DIV", "ARMY", "CDR", "BOMB", "MINE", "FLAG"
    )

    private var mode = Mode.REVEALED
    private var board = IntArray(N)
    /** 1 = 玩家1（人机时即真人；双人时红方/下方），-1 = 玩家2（人机时即电脑；双人时黑方/上方）。 */
    private var turnPlayer = 1
    /** 玩家1 执的颜色：明棋/暗棋固定为红方(1)；翻棋首翻后确定，未定色前为 0。 */
    private var humanSide = 1
    private var colorsDecided = true
    private var setupPhase = false
    /** 暗棋：玩家已经知道的“电脑棋子”位置。 */
    private var humanKnown = BooleanArray(N)
    /** 暗棋：电脑已经知道的“玩家棋子”位置。 */
    private var aiKnown = BooleanArray(N)
    /** 翻棋：各点是否已经翻开。 */
    private var shown = BooleanArray(N)
    private var idlePlies = 0
    private var selected = -1
    private var lastFrom = -1
    private var lastTo = -1
    private var over = false
    private var message = ""
    private var note = ""
    private var aiGen = 0
    private var hintGen = 0
    private var hintFrom = -1
    private var hintTo = -1
    private var hintMsg: String? = null
    private lateinit var boardView: JunqiView
    private lateinit var tvStatus: TextView
    private lateinit var tvTitle: TextView
    private lateinit var dialogs: DialogManager
    private var cfg = OtherPlayConfig()
    private val undo = SnapshotUndo()
    private val boardKey = "junqi"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_other_play)
        applyOtherPlayInsets()
        mode = loadMode()
        cfg = OtherPlayPanels.load(this, boardKey)
        if (mode == Mode.HIDDEN) cfg.pvp = false
        dialogs = DialogManager(this, findViewById(R.id.overlayContainer))
        findViewById<FrameLayout>(R.id.overlayContainer).apply {
            isClickable = true
            setOnClickListener { dialogs.back() }
        }
        tvTitle = findViewById(R.id.tvTitle)
        tvStatus = findViewById(R.id.tvStatus)
        boardView = JunqiView(this).also { it.flipped = cfg.flipped }
        findViewById<FrameLayout>(R.id.boardHost).addView(boardView)
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfig(resetAfter = true) }
        findViewById<TextView>(R.id.btnSettings).apply {
            visibility = View.VISIBLE
            setOnClickListener { showConfig(resetAfter = false) }
        }
        findViewById<TextView>(R.id.btnExtra).setOnClickListener { if (setupPhase) startPlay() }
        bindUndoButton { onUndo() }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        applyModeUi()
        if (!restoreState()) reset()
    }

    // ---------------- 设置与模式 ----------------

    private fun loadMode(): Mode {
        val ord = getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("mode", 0)
        return Mode.values().getOrElse(ord) { Mode.REVEALED }
    }

    private fun saveMode() {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt("mode", mode.ordinal).apply()
    }

    private fun firstLabelsFor(m: Mode, pvp: Boolean): List<String> = when (m) {
        Mode.FLIP -> if (pvp) listOf("玩家1先翻", "玩家2先翻") else listOf("玩家先手", "电脑先手")
        else -> if (pvp) listOf("红方先手", "黑方先手") else listOf("红方先走", "黑方先走")
    }

    private fun showConfig(resetAfter: Boolean) {
        if (dialogs.isOpen) return
        val oldMode = mode
        val pvpOptions = ArrayList<String>()
        pvpOptions.add("人机对战")
        if (mode != Mode.HIDDEN) pvpOptions.add("双人同机")
        val initPvpIdx = if (cfg.pvp && mode != Mode.HIDDEN) 1 else 0
        val firstOptions = ArrayList(firstLabelsFor(mode, cfg.pvp && mode != Mode.HIDDEN))
        lateinit var pvpRow: OptionRow
        lateinit var firstRow: OptionRow
        lateinit var modeRow: OptionRow
        modeRow = OptionRow(
            label = "玩法模式",
            options = listOf("明棋（双方可见）", "暗棋（布阵暗置）", "翻棋（翻翻棋）"),
            index = mode.ordinal,
            onChanged = { _ ->
                val nm = Mode.values()[modeRow.index]
                pvpOptions.clear()
                pvpOptions.add("人机对战")
                if (nm != Mode.HIDDEN) pvpOptions.add("双人同机")
                if (pvpRow.index !in pvpOptions.indices) pvpRow.index = 0
                if (nm == Mode.HIDDEN) pvpRow.index = 0
                val fo = firstLabelsFor(nm, nm != Mode.HIDDEN && pvpRow.index == 1)
                firstOptions.clear()
                firstOptions.addAll(fo)
                if (firstRow.index !in firstOptions.indices) firstRow.index = 0
            }
        )
        pvpRow = OptionRow("对战模式", pvpOptions, initPvpIdx, onChanged = { _ ->
            val nm = Mode.values()[modeRow.index]
            val fo = firstLabelsFor(nm, nm != Mode.HIDDEN && pvpRow.index == 1)
            firstOptions.clear()
            firstOptions.addAll(fo)
            if (firstRow.index !in firstOptions.indices) firstRow.index = 0
        })
        firstRow = OptionRow("先手", firstOptions, if (cfg.secondFirst) 1 else 0)
        val aiRow = OptionRow("电脑等级", listOf("入门", "进阶", "大师"), cfg.aiLevel)
        val hintRow = OptionRow("提示等级", listOf("基础", "标准", "深度"), cfg.hintLevel)
        val flipRow = OptionRow("翻转棋盘", listOf("正向", "翻转 180°"), if (cfg.flipped) 1 else 0)
        dialogs.showOptionPanel(
            if (resetAfter) "军棋 · 新局设置" else "军棋 · 设置",
            listOf(modeRow, pvpRow, firstRow, aiRow, hintRow, flipRow)
        ) {
            val newMode = Mode.values()[modeRow.index]
            val newPvp = if (newMode == Mode.HIDDEN) false else pvpRow.index == 1
            val modeChanged = newMode != oldMode
            cfg.pvp = newPvp
            cfg.secondFirst = firstRow.index == 1
            cfg.aiLevel = aiRow.index.coerceIn(0, 2)
            cfg.hintLevel = hintRow.index.coerceIn(0, 2)
            cfg.flipped = flipRow.index == 1
            mode = newMode
            OtherPlayPanels.save(this, boardKey, cfg)
            saveMode()
            boardView.flipped = cfg.flipped
            if (resetAfter || modeChanged) {
                reset()
                if (modeChanged && !resetAfter) {
                    Toast.makeText(this, "已切换到${mode.label}并开始新局", Toast.LENGTH_SHORT).show()
                }
            } else {
                applyModeUi()
                if (!setupPhase && !cfg.pvp && turnPlayer == -1) aiTurn() else update()
            }
        }
    }

    private fun applyModeUi() {
        tvTitle.text = mode.title
        val extra = findViewById<TextView>(R.id.btnExtra)
        val hint = findViewById<TextView>(R.id.btnHint)
        if (setupPhase) {
            extra.visibility = View.VISIBLE
            extra.text = "开始"
            hint.visibility = View.GONE
        } else {
            extra.visibility = View.GONE
            hint.visibility = View.VISIBLE
        }
    }

    // ---------------- 持久化 ----------------

    private fun bits(b: BooleanArray): String = buildString {
        for (x in b) append(if (x) '1' else '0')
    }

    private fun parseBits(s: String): BooleanArray? {
        if (s.length != N) return null
        val out = BooleanArray(N)
        for (i in 0 until N) {
            when (s[i]) {
                '0' -> out[i] = false
                '1' -> out[i] = true
                else -> return null
            }
        }
        return out
    }

    private fun exportSnapshot(): String = listOf(
        SNAP_VERSION,
        mode.ordinal.toString(),
        if (setupPhase) "1" else "0",
        board.joinToString(","),
        turnPlayer.toString(),
        humanSide.toString(),
        if (colorsDecided) "1" else "0",
        bits(humanKnown),
        bits(aiKnown),
        bits(shown),
        lastFrom.toString(),
        lastTo.toString(),
        if (over) "1" else "0",
        idlePlies.toString(),
        message.replace("|", "｜")
    ).joinToString("|")

    private fun persist() {
        if (!::boardView.isInitialized || !::tvStatus.isInitialized) return
        GameStore.put(this, "junqi_state", exportSnapshot())
    }

    private fun restoreState(raw: String? = GameStore.get(this, "junqi_state")): Boolean {
        if (raw == null) return false
        if (raw.startsWith("$SNAP_VERSION|")) {
            val p = raw.split("|", limit = 15)
            if (p.size < 15) return false
            val m = Mode.values().getOrNull(p[1].toIntOrNull() ?: return false) ?: return false
            val setup = when (p[2]) { "0" -> false; "1" -> true; else -> return false }
            val vals = p[3].split(",").map { it.toIntOrNull() ?: return false }
            if (vals.size != N || vals.any { it !in -12..12 }) return false
            val tp = p[4].toIntOrNull() ?: return false
            if (tp != 1 && tp != -1) return false
            val hs = p[5].toIntOrNull() ?: return false
            if (hs !in -1..1) return false
            val cd = when (p[6]) { "0" -> false; "1" -> true; else -> return false }
            val hk = parseBits(p[7]) ?: return false
            val ak = parseBits(p[8]) ?: return false
            val sh = parseBits(p[9]) ?: return false
            val lf = p[10].toIntOrNull() ?: return false
            val lt = p[11].toIntOrNull() ?: return false
            if (lf !in -1 until N || lt !in -1 until N) return false
            val ov = when (p[12]) { "0" -> false; "1" -> true; else -> return false }
            val idle = p[13].toIntOrNull() ?: return false
            if (idle < 0) return false
            if (m != Mode.FLIP) {
                if (hs != 1 || !cd) return false
            } else {
                if (setup) return false
                if (cd && hs == 0) return false
                if (!cd && hs != 0) return false
            }
            // 清理无效掩码
            for (i in 0 until N) {
                if (m == Mode.FLIP) {
                    if (vals[i] == 0) sh[i] = false
                    hk[i] = false; ak[i] = false
                } else if (m == Mode.HIDDEN) {
                    if (vals[i] == 0 || JunqiRules.side(vals[i]) == 1) {
                        hk[i] = false
                    }
                    if (vals[i] == 0 || JunqiRules.side(vals[i]) == -1) {
                        ak[i] = false
                    }
                } else {
                    hk.fill(false); ak.fill(false)
                }
            }
            aiGen++; hintGen++
            mode = m
            setupPhase = setup
            board = vals.toIntArray()
            turnPlayer = tp
            humanSide = hs
            colorsDecided = cd
            humanKnown = if (m == Mode.HIDDEN) hk else BooleanArray(N)
            aiKnown = if (m == Mode.HIDDEN) ak else BooleanArray(N)
            shown = if (m == Mode.FLIP) sh else BooleanArray(N) { true }
            lastFrom = lf; lastTo = lt; over = ov; idlePlies = idle; message = p[14]
            selected = -1; note = ""
            clearHint()
            applyModeUi()
            update()
            if (!over && !setupPhase && !cfg.pvp && turnPlayer == -1) aiTurn()
            return true
        }
        // 旧版 6 段存档：一律按明棋恢复，保持老玩家进度
        val p = raw.split("|", limit = 6)
        if (p.size < 6) return false
        val vals = p[0].split(",").map { it.toIntOrNull() ?: return false }
        if (vals.size != N || vals.any { it !in -12..12 }) return false
        val t = p[1].toIntOrNull() ?: return false
        if (t != 1 && t != -1) return false
        val lf = p[2].toIntOrNull() ?: return false
        val lt = p[3].toIntOrNull() ?: return false
        if (lf !in -1 until N || lt !in -1 until N) return false
        aiGen++; hintGen++
        mode = Mode.REVEALED
        setupPhase = false
        board = vals.toIntArray()
        humanSide = 1; colorsDecided = true
        turnPlayer = if (t == 1) 1 else -1
        humanKnown = BooleanArray(N); aiKnown = BooleanArray(N)
        shown = BooleanArray(N) { true }
        lastFrom = lf; lastTo = lt; over = p[4] == "1"; message = p[5]
        idlePlies = 0; selected = -1; note = ""
        clearHint()
        applyModeUi()
        update()
        if (!over && !cfg.pvp && turnPlayer == -1) aiTurn()
        return true
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun reset() {
        aiGen++
        hintGen++
        undo.clear()
        humanKnown = BooleanArray(N)
        aiKnown = BooleanArray(N)
        shown = BooleanArray(N)
        idlePlies = 0
        selected = -1; lastFrom = -1; lastTo = -1; over = false; message = ""; note = ""
        clearHint()
        humanSide = 1; colorsDecided = true
        turnPlayer = if (cfg.secondFirst) -1 else 1
        when (mode) {
            Mode.REVEALED, Mode.HIDDEN -> {
                board = JunqiRules.initialState()
                setupPhase = true
                shown.fill(true)
            }
            Mode.FLIP -> {
                board = JunqiRules.flipInitialState()
                setupPhase = false
                humanSide = 0; colorsDecided = false
                // FLIP 的 cfg.secondFirst 含义：false=玩家先手，true=电脑/玩家2先手
            }
        }
        applyModeUi()
        update()
        if (!setupPhase && !cfg.pvp && turnPlayer == -1) aiTurn()
    }

    private fun startPlay() {
        if (!setupPhase) return
        setupPhase = false
        undo.clear()
        selected = -1
        lastFrom = -1; lastTo = -1
        hintGen++
        clearHint()
        note = ""
        applyModeUi()
        update()
        if (!cfg.pvp && turnPlayer == -1) aiTurn()
    }

    private fun clearHint() {
        hintFrom = -1; hintTo = -1; hintMsg = null
    }

    // ---------------- 玩家身份 / 文案 ----------------

    private fun sideName(side: Int): String = if (side == 1) "红方" else "黑方"

    /** 玩家编号(1/-1)对应执子颜色；翻棋定色前返回 0。 */
    private fun sideOfPlayer(player: Int): Int = when {
        mode != Mode.FLIP -> player // 明棋/暗棋：玩家1=红(+1)，玩家2=黑(-1)
        !colorsDecided -> 0
        player == 1 -> humanSide
        else -> -humanSide
    }

    private fun playerOfSide(side: Int): Int = when {
        mode != Mode.FLIP -> if (side == 1) 1 else -1
        humanSide == 0 -> if (side == 1) 1 else -1
        side == humanSide -> 1
        else -> -1
    }

    private fun sideToMove(): Int = sideOfPlayer(turnPlayer)

    private fun isHumanTurn(): Boolean = cfg.pvp || turnPlayer == 1

    private fun actorName(player: Int): String = when {
        cfg.pvp && mode == Mode.FLIP -> if (player == 1) "玩家1" else "玩家2"
        cfg.pvp -> if (player == 1) "红方" else "黑方"
        player == 1 -> "你"
        else -> "电脑"
    }

    private fun pieceLabel(side: Int, type: Int): String {
        val owner = when {
            cfg.pvp && mode != Mode.FLIP -> sideName(side)
            cfg.pvp && mode == Mode.FLIP -> {
                if (humanSide == 0) sideName(side)
                else if (side == humanSide) "玩家1" else "玩家2"
            }
            else -> if (side == humanSide) "你" else "电脑"
        }
        return if (owner == "你" || owner == "电脑" || owner.startsWith("玩家")) {
            "${owner}的${names[type]}"
        } else {
            "$owner${names[type]}"
        }
    }

    private fun sideOwnershipText(): String = if (cfg.pvp) {
        "玩家1执${sideName(humanSide)}，玩家2执${sideName(-humanSide)}"
    } else {
        "你执${sideName(humanSide)}（${if (humanSide == 1) "下方" else "上方"}），电脑执${sideName(-humanSide)}"
    }

    private fun flagWinText(winnerPlayer: Int): String = when {
        cfg.pvp && mode != Mode.FLIP -> "${if (winnerPlayer == 1) "红方" else "黑方"}扛走对方军旗，获胜！"
        cfg.pvp -> "玩家${if (winnerPlayer == 1) 1 else 2}（${sideName(sideOfPlayer(winnerPlayer))}）扛走对方军旗，获胜！"
        winnerPlayer == 1 -> "你扛走对方军旗，赢了！"
        else -> "电脑扛走你的军旗，你输了"
    }

    private fun noMoveWinText(winnerPlayer: Int): String = when {
        cfg.pvp && mode != Mode.FLIP -> "${if (winnerPlayer == 1) "红方" else "黑方"}获胜！对方无子可动"
        cfg.pvp && mode == Mode.FLIP -> "玩家${if (winnerPlayer == 1) 1 else 2}（${sideName(sideOfPlayer(winnerPlayer))}）获胜！对方无棋可走"
        winnerPlayer == 1 -> "对方无子可动，你赢了！"
        else -> "你无子可动，输了！"
    }

    // ---------------- 走棋与碰子 ----------------

    private fun combatText(attacker: Int, defender: Int, res: JunqiRules.MoveResult, to: Int): String {
        val a = pieceLabel(JunqiRules.side(attacker), JunqiRules.abs(attacker))
        val d = pieceLabel(JunqiRules.side(defender), JunqiRules.abs(defender))
        val outcome = when {
            res.capturedFlag -> "扛旗获胜"
            board[to] == 0 -> "同归于尽"
            res.attackerMovedTo == to && JunqiRules.abs(defender) == JunqiRules.MINE &&
                JunqiRules.abs(attacker) == JunqiRules.ENGINEER -> "工兵排雷成功"
            res.attackerMovedTo == to && board[to] == attacker -> "$a 胜"
            else -> "$d 胜"
        }
        return "碰子：$a × $d → $outcome"
    }

    /** 暗棋碰子后：存活子向对方亮明；普通移动保持原来的公开状态。 */
    private fun applyHiddenMoveMasks(m: JunqiRules.Move, defender: Int) {
        val oldHumanFrom = humanKnown[m.from]
        val oldAiFrom = aiKnown[m.from]
        humanKnown[m.from] = false
        aiKnown[m.from] = false
        val surv = board[m.to]
        if (surv == 0) {
            humanKnown[m.to] = false
            aiKnown[m.to] = false
            return
        }
        val survSide = JunqiRules.side(surv)
        if (defender != 0) {
            // 碰子亮明存活者
            if (survSide == humanSide) {
                aiKnown[m.to] = true
                humanKnown[m.to] = false
            } else {
                humanKnown[m.to] = true
                aiKnown[m.to] = false
            }
        } else {
            if (survSide == humanSide) {
                aiKnown[m.to] = oldAiFrom
                humanKnown[m.to] = false
            } else {
                humanKnown[m.to] = oldHumanFrom
                aiKnown[m.to] = false
            }
        }
    }

    /** 暗棋：司令阵亡后亮出该方军旗；返回本步新亮旗的阵营。 */
    private fun revealCommanderFlags(hadRedCmd: Boolean, hadBlackCmd: Boolean): List<Int> {
        val out = ArrayList<Int>()
        for (s in intArrayOf(1, -1)) {
            val had = if (s == 1) hadRedCmd else hadBlackCmd
            if (had && !JunqiRules.hasCommander(board, s)) {
                val fp = board.indexOfFirst { JunqiRules.side(it) == s && JunqiRules.abs(it) == JunqiRules.FLAG }
                if (fp >= 0) {
                    if (s == humanSide) aiKnown[fp] = true else humanKnown[fp] = true
                }
                out.add(s)
            }
        }
        return out
    }

    private fun doMove(m: JunqiRules.Move, moverSide: Int) {
        hintGen++
        clearHint()
        note = ""
        selected = -1
        val attacker = board[m.from]
        val defender = board[m.to]
        val hadRedCmd = JunqiRules.hasCommander(board, 1)
        val hadBlackCmd = JunqiRules.hasCommander(board, -1)
        val res = JunqiRules.applyMove(board, m)
        if (res.illegal) {
            note = "该走法不符合规则"
            update()
            return
        }
        lastFrom = m.from; lastTo = m.to
        if (mode == Mode.HIDDEN) applyHiddenMoveMasks(m, defender)
        var revealNote = ""
        if (mode == Mode.HIDDEN) {
            val revealed = revealCommanderFlags(hadRedCmd, hadBlackCmd)
            if (revealed.isNotEmpty()) {
                revealNote = revealed.joinToString("、") { "${sideName(it)}司令阵亡，军旗亮出" }
            }
        }
        val moverPlayer = playerOfSide(moverSide)
        if (defender != 0) {
            val combat = combatText(attacker, defender, res, m.to)
            note = if (revealNote.isNotEmpty()) "$combat；$revealNote" else combat
            Toast.makeText(this, note, Toast.LENGTH_LONG).show()
        } else if (revealNote.isNotEmpty()) {
            note = revealNote
            Toast.makeText(this, note, Toast.LENGTH_LONG).show()
        }
        if (res.capturedFlag) {
            over = true
            message = flagWinText(moverPlayer)
            update()
            return
        }
        if (mode == Mode.FLIP) {
            if (defender != 0) idlePlies = 0 else idlePlies++
            if (idlePlies >= FLIP_DRAW_PLIES) {
                over = true
                message = "连续${FLIP_DRAW_PLIES}步既没有翻棋也没有交战，判和棋"
                update()
                return
            }
            finishFlipTurn(moverPlayer)
            return
        }
        val nextPlayer = -moverPlayer
        val nextSide = sideOfPlayer(nextPlayer)
        if (JunqiRules.legalMoves(board, nextSide).isEmpty()) {
            over = true
            message = noMoveWinText(moverPlayer)
            update()
            return
        }
        turnPlayer = nextPlayer
        if (!cfg.pvp && turnPlayer == -1) aiTurn() else update()
    }

    // ---------------- 翻棋动作 ----------------

    private fun hasAnyFlipAction(side: Int): Boolean {
        if (JunqiRules.hasHiddenPiece(board, shown)) return true
        return JunqiRules.legalMoves(board, side, shown, flipMode = true).isNotEmpty()
    }

    private fun finishFlipTurn(moverPlayer: Int) {
        val nextPlayer = -moverPlayer
        turnPlayer = nextPlayer
        val nextSide = sideOfPlayer(nextPlayer)
        if (!hasAnyFlipAction(nextSide)) {
            over = true
            message = noMoveWinText(moverPlayer)
            update()
            return
        }
        if (!cfg.pvp && turnPlayer == -1) aiTurn() else update()
    }

    private fun doFlip(i: Int) {
        hintGen++
        clearHint()
        note = ""
        val code = board[i]
        if (code == 0 || shown[i]) return
        val actor = turnPlayer
        val cSide = JunqiRules.side(code)
        shown[i] = true
        selected = -1
        lastFrom = -1; lastTo = i
        idlePlies = 0
        var base = "${actorName(actor)}翻开了${sideName(cSide)}的${names[JunqiRules.abs(code)]}"
        if (!colorsDecided) {
            humanSide = if (actor == 1) cSide else -cSide
            colorsDecided = true
            base += "；${sideOwnershipText()}"
        }
        note = base
        Toast.makeText(this, base, Toast.LENGTH_SHORT).show()
        finishFlipTurn(actor)
    }

    private fun doFlipMove(m: JunqiRules.Move, moverSide: Int) {
        hintGen++
        clearHint()
        note = ""
        selected = -1
        val attacker = board[m.from]
        val defender = board[m.to]
        val res = JunqiRules.applyMove(board, m, minesMustBeCleared = true)
        if (res.illegal) {
            note = "对方还有地雷未挖完，不能扛军旗"
            update()
            return
        }
        lastFrom = m.from; lastTo = m.to
        shown[m.from] = false
        shown[m.to] = board[m.to] != 0
        val moverPlayer = playerOfSide(moverSide)
        if (defender != 0) {
            val combat = combatText(attacker, defender, res, m.to)
            note = combat
            Toast.makeText(this, combat, Toast.LENGTH_LONG).show()
        }
        if (res.capturedFlag) {
            over = true
            message = flagWinText(moverPlayer)
            update()
            return
        }
        if (defender != 0) idlePlies = 0 else idlePlies++
        if (idlePlies >= FLIP_DRAW_PLIES) {
            over = true
            message = "连续${FLIP_DRAW_PLIES}步既没有翻棋也没有交战，判和棋"
            update()
            return
        }
        finishFlipTurn(moverPlayer)
    }

    private fun onFlipTap(i: Int) {
        val code = board[i]
        if (code != 0 && !shown[i]) {
            // 翻棋：背面棋子只能翻开，不能当作攻击目标；若之前选了明子则取消选择直接翻
            undo.record(exportSnapshot())
            doFlip(i)
            return
        }
        if (!colorsDecided) return
        val mySide = sideToMove()
        if (selected >= 0) {
            val mv = JunqiRules.legalMoves(board, mySide, shown, flipMode = true)
                .firstOrNull { it.from == selected && it.to == i }
            if (mv != null) {
                undo.record(exportSnapshot())
                doFlipMove(mv, mySide)
                return
            }
            if (code != 0 && shown[i] && JunqiRules.side(code) == mySide) {
                selected = i
                hintGen++; clearHint()
                update()
                return
            }
            if (code != 0 && shown[i] && JunqiRules.side(code) != mySide) {
                val msg = when {
                    JunqiRules.isCamp(i) -> "行营里的棋子不能被攻击"
                    JunqiRules.abs(code) == JunqiRules.FLAG && JunqiRules.hasMine(board, -mySide) ->
                        "对方还有地雷未挖完，不能扛军旗"
                    else -> "这枚棋子不能走到这里"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
            selected = -1
            hintGen++; clearHint()
            update()
            return
        }
        if (code != 0 && shown[i] && JunqiRules.side(code) == mySide) {
            val t = JunqiRules.abs(code)
            if (t == JunqiRules.FLAG || t == JunqiRules.MINE) {
                Toast.makeText(this, "${names[t]}不能移动", Toast.LENGTH_SHORT).show()
            } else {
                selected = i
                hintGen++; clearHint()
                update()
            }
        } else if (code != 0 && shown[i]) {
            Toast.makeText(this, "先选一枚己方明子，再点目标", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------- 布阵阶段 ----------------

    private fun onSetupTap(i: Int) {
        val bothSides = cfg.pvp && mode == Mode.REVEALED
        if (selected < 0) {
            if (board[i] == 0 || (!bothSides && JunqiRules.side(board[i]) != humanSide)) {
                Toast.makeText(
                    this,
                    if (bothSides) "布阵阶段只能点击棋子进行交换" else "布阵阶段只能点击己方棋子进行交换",
                    Toast.LENGTH_SHORT
                ).show()
                return
            }
            selected = i
            update()
            return
        }
        if (i == selected) {
            selected = -1
            update()
            return
        }
        if (board[i] == 0) {
            Toast.makeText(this, "只能与棋子交换位置", Toast.LENGTH_SHORT).show()
            return
        }
        val s1 = JunqiRules.side(board[selected])
        val s2 = JunqiRules.side(board[i])
        if (s1 != s2 || (!bothSides && s1 != humanSide)) {
            Toast.makeText(this, "只能交换同一方的棋子", Toast.LENGTH_SHORT).show()
            return
        }
        val snap = exportSnapshot()
        val a = selected
        val err = JunqiRules.swapSetup(board, s1, a, i)
        selected = -1
        if (err == null) {
            undo.record(snap)
            lastFrom = a; lastTo = i
        } else {
            Toast.makeText(this, "不能这样交换：$err", Toast.LENGTH_LONG).show()
        }
        update()
    }

    // ---------------- 提示 / AI ----------------

    private fun onHint() {
        if (setupPhase) {
            Toast.makeText(this, "布阵阶段请先完成布阵，再点「开始」", Toast.LENGTH_LONG).show()
            return
        }
        if (over) {
            Toast.makeText(this, "本局已结束，点「新局」再来一局", Toast.LENGTH_SHORT).show()
            return
        }
        if (!isHumanTurn()) {
            Toast.makeText(this, "电脑正在走棋，请稍候", Toast.LENGTH_SHORT).show()
            return
        }
        val modeNow = mode
        val colorsNow = colorsDecided
        val humanNow = humanSide
        val side = sideToMove()
        val gen = ++hintGen
        val snapBoard = board.copyOf()
        val snapShown = shown.copyOf()
        val snapKnown = humanKnown.copyOf()
        val (depth, time) = OtherPlayPanels.hintBudget(cfg)
        val levelName = listOf("基础", "标准", "深度")[cfg.hintLevel.coerceIn(0, 2)]
        Toast.makeText(this, "正在计算提示…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val choice: Pair<Int, Int>? = withContext(Dispatchers.Default) {
                when (modeNow) {
                    Mode.REVEALED -> synchronized(JunqiAi) {
                        JunqiAi.bestMove(snapBoard, side, depth, time)?.let { it.from to it.to }
                    }
                    Mode.HIDDEN -> JunqiHiddenAi.bestMove(snapBoard, side, snapKnown, time)?.let { it.from to it.to }
                    Mode.FLIP -> {
                        if (!colorsNow) {
                            var best = -1
                            var bestSc = Int.MIN_VALUE
                            for (j in 0 until N) {
                                if (snapBoard[j] != 0 && !snapShown[j]) {
                                    val r = j / COLS; val c = j % COLS
                                    val sc = -(kotlin.math.abs(r * 2 - 11) + kotlin.math.abs(c * 2 - 4))
                                    if (sc > bestSc) { bestSc = sc; best = j }
                                }
                            }
                            if (best >= 0) -1 to best else null
                        } else {
                            when (val act = JunqiFlipAi.bestAction(snapBoard, snapShown, humanNow, Random(0))) {
                                is JunqiFlipAi.FlipAction.Move -> act.move.from to act.move.to
                                is JunqiFlipAi.FlipAction.Flip -> -1 to act.pos
                                null -> null
                            }
                        }
                    }
                }
            }
            if (gen != hintGen || over || setupPhase || mode != modeNow) return@launch
            if (!board.contentEquals(snapBoard)) return@launch
            if (modeNow == Mode.FLIP && (!shown.contentEquals(snapShown) || colorsDecided != colorsNow)) return@launch
            if (!cfg.pvp && turnPlayer != 1) return@launch
            if (choice == null) {
                Toast.makeText(this@JunqiActivity, "当前没有合法走法", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val from = choice.first
            val to = choice.second
            hintFrom = from; hintTo = to
            if (from >= 0) {
                val targetText = when {
                    snapBoard[to] == 0 -> "空位"
                    modeNow == Mode.HIDDEN && !snapKnown[to] -> "未探明棋子（结果未知）"
                    else -> "${sideName(JunqiRules.side(snapBoard[to]))}的${names[JunqiRules.abs(snapBoard[to])]}"
                }
                selected = if (JunqiRules.side(snapBoard[from]) == side) from else -1
                hintMsg = "提示（$levelName）：${from / COLS + 1}行${from % COLS + 1}列" +
                    "${names[JunqiRules.abs(snapBoard[from])]} → ${to / COLS + 1}行${to % COLS + 1}列" +
                    "（$targetText），点目标格落子"
            } else {
                selected = -1
                hintMsg = "提示（$levelName）：建议翻开 ${to / COLS + 1}行${to % COLS + 1}列 的暗子"
            }
            Toast.makeText(this@JunqiActivity, hintMsg, Toast.LENGTH_LONG).show()
            update()
        }
    }

    private fun aiTurn() {
        if (over || cfg.pvp || setupPhase) return
        val modeNow = mode
        val colorsNow = colorsDecided
        val humanNow = humanSide
        aiGen++
        val gen = aiGen
        val snapBoard = board.copyOf()
        val snapShown = shown.copyOf()
        val snapKnown = aiKnown.copyOf()
        val (depth, time) = OtherPlayPanels.aiBudget(cfg)
        update()
        lifecycleScope.launch {
            if (modeNow == Mode.FLIP) {
                val action: JunqiFlipAi.FlipAction? = withContext(Dispatchers.Default) {
                    if (!colorsNow) {
                        var best = -1
                        var bestSc = Int.MIN_VALUE
                        for (j in 0 until N) {
                            if (snapBoard[j] != 0 && !snapShown[j]) {
                                val r = j / COLS; val c = j % COLS
                                val sc = -(kotlin.math.abs(r * 2 - 11) + kotlin.math.abs(c * 2 - 4))
                                if (sc > bestSc) { bestSc = sc; best = j }
                            }
                        }
                        if (best >= 0) JunqiFlipAi.FlipAction.Flip(best) else null
                    } else {
                        JunqiFlipAi.bestAction(snapBoard, snapShown, -humanNow, Random.Default)
                    }
                }
                if (gen != aiGen || over || turnPlayer != -1 || mode != Mode.FLIP) return@launch
                when (action) {
                    null -> {
                        over = true
                        message = if (colorsNow) noMoveWinText(1) else "没有可翻开的棋子"
                        update()
                    }
                    is JunqiFlipAi.FlipAction.Flip -> doFlip(action.pos)
                    is JunqiFlipAi.FlipAction.Move -> doFlipMove(action.move, -humanNow)
                }
            } else {
                val mv: JunqiRules.Move? = withContext(Dispatchers.Default) {
                    if (modeNow == Mode.REVEALED) {
                        synchronized(JunqiAi) { JunqiAi.bestMove(snapBoard, -1, depth, time) }
                    } else {
                        JunqiHiddenAi.bestMove(snapBoard, -1, snapKnown, time)
                    }
                }
                if (gen != aiGen || over || turnPlayer != -1 || mode != modeNow) return@launch
                if (mv == null) {
                    over = true
                    message = noMoveWinText(1)
                    update()
                    return@launch
                }
                doMove(mv, sideOfPlayer(-1))
            }
        }
    }

    // ---------------- 点击 / 撤回 ----------------

    private fun onTap(i: Int) {
        if (setupPhase) {
            onSetupTap(i)
            return
        }
        if (over || !isHumanTurn()) return
        if (mode == Mode.FLIP) {
            onFlipTap(i)
            return
        }
        val side = sideToMove()
        if (selected >= 0) {
            val mv = JunqiRules.legalMoves(board, side).firstOrNull { it.from == selected && it.to == i }
            if (mv != null) {
                undo.record(exportSnapshot())
                doMove(mv, side)
                return
            }
        }
        hintGen++
        clearHint()
        selected = if (JunqiRules.side(board[i]) == side) i else -1
        update()
    }

    private fun onUndo() {
        if (setupPhase) {
            val snap = undo.pop()
            if (snap == null) { toastUndoEmpty(); return }
            if (!restoreState(snap)) toastUndoEmpty()
            return
        }
        if (selected >= 0) {
            selected = -1
            hintGen++
            clearHint()
            Toast.makeText(this, "已取消棋子选择", Toast.LENGTH_SHORT).show()
            update()
            return
        }
        val snap = undo.pop()
        if (snap == null) { toastUndoEmpty(); return }
        aiGen++; hintGen++
        if (!restoreState(snap)) toastUndoEmpty()
    }

    // ---------------- 状态与棋盘绘制 ----------------

    private fun turnPrompt(): String {
        if (!isHumanTurn()) {
            return when {
                mode == Mode.FLIP && !colorsDecided -> "电脑先手，正在翻开第一枚暗子…"
                mode == Mode.FLIP -> "电脑（${sideName(-humanSide)}）思考中…"
                mode == Mode.HIDDEN -> "电脑思考中…（它的暗子位置保密）"
                else -> "电脑思考中…"
            }
        }
        return when (mode) {
            Mode.FLIP -> {
                if (!colorsDecided) {
                    val who = if (cfg.pvp) (if (turnPlayer == 1) "玩家1" else "玩家2") else "你"
                    "${who}先手 · 点任意暗子翻开，翻到的颜色归翻棋方"
                } else {
                    val hiddenCnt = (0 until N).count { board[it] != 0 && !shown[it] }
                    val who = if (cfg.pvp) {
                        "${if (turnPlayer == 1) "玩家1" else "玩家2"}（${sideName(sideToMove())}）"
                    } else "你（${sideName(humanSide)}）"
                    "${who}回合 · 场上还剩${hiddenCnt}枚暗子 · 点暗子翻开，或走一枚己方明子"
                }
            }
            Mode.HIDDEN -> "你的回合（红方）· 点己方棋子再点目标；电脑暗子由系统裁判"
            Mode.REVEALED -> if (cfg.pvp) {
                "${if (turnPlayer == 1) "红方（下方）" else "黑方（上方）"}回合 · 选棋子再点目标"
            } else {
                "你的回合（红方）· 选棋子再点目标"
            }
        }
    }

    private fun briefTurn(): String {
        if (!isHumanTurn()) {
            return if (mode == Mode.FLIP) {
                if (!colorsDecided) "电脑先手翻棋…" else "电脑（${sideName(-humanSide)}）思考中…"
            } else "电脑思考中…"
        }
        return when (mode) {
            Mode.FLIP -> if (!colorsDecided) {
                if (cfg.pvp) "${if (turnPlayer == 1) "玩家1" else "玩家2"}翻棋" else "轮到你翻棋"
            } else {
                if (cfg.pvp) "${if (turnPlayer == 1) "玩家1" else "玩家2"}（${sideName(sideToMove())}）回合，翻暗子或走明子"
                else "你（${sideName(humanSide)}）回合，翻暗子或走明子"
            }
            else -> if (cfg.pvp) "${if (turnPlayer == 1) "红方" else "黑方"}回合" else "轮到你走棋"
        }
    }

    private fun update() {
        tvStatus.text = when {
            over -> message
            setupPhase -> if (cfg.pvp && mode == Mode.REVEALED) {
                "布阵（双人）：点两枚同色棋子交换；军旗须大本营、地雷限后两排、炸弹禁前排，完成后点「开始」"
            } else {
                "布阵：点两枚己方棋子交换；军旗须大本营、地雷限后两排、炸弹禁前排，完成后点「开始」"
            }
            hintMsg != null -> hintMsg!!
            else -> {
                val prompt = turnPrompt()
                if (note.isNotEmpty()) {
                    val brief = briefTurn()
                    // 状态栏只有两行：碰子详情优先完整展示，短回合提示仅在放得下时追加
                    if (I18n.isEnglish(this)) {
                        val n = I18n.tr(this, note)
                        val b = I18n.tr(this, brief)
                        if (n.length + b.length + 3 <= 50) "$n · $b" else n
                    } else {
                        if (note.length + brief.length + 3 <= 50) "$note · $brief" else note
                    }
                } else prompt
            }
        }
        boardView.invalidate()
        persist()
    }

    private inner class JunqiView(c: Context) : View(c) {
        private val bg = Paint().apply { color = Color.parseColor("#E3F2DD") }
        private val roadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#7E9C78"); style = Paint.Style.STROKE; strokeWidth = 2.5f
        }
        private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#334F33"); style = Paint.Style.STROKE; strokeWidth = 6f
        }
        private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F8FFF4") }
        private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4C6B45"); style = Paint.Style.STROKE; strokeWidth = 3f
        }
        private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C62828") }
        private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#263238") }
        private val hiddenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#455A64") }
        private val hiddenBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B0BEC5"); style = Paint.Style.STROKE; strokeWidth = 2.5f
        }
        private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66FFCA28") }
        private val lastPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66FFE082") }
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FFFF6D00"); style = Paint.Style.STROKE; strokeWidth = 5f
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
        private val hiddenTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#ECEFF1"); textAlign = Paint.Align.CENTER
        }
        private var dx = 0f; private var dy = 0f; private var ox = 0f; private var oy = 0f
        var flipped = false

        private fun px(c: Int) = ox + c * dx
        private fun py(r: Int) = oy + r * dy

        private fun faceUp(i: Int, code: Int): Boolean = when (mode) {
            Mode.REVEALED -> true
            Mode.HIDDEN -> JunqiRules.side(code) == humanSide || humanKnown[i]
            Mode.FLIP -> shown[i]
        }

        override fun onDraw(canvas: Canvas) {
            canvas.save()
            if (flipped) { canvas.translate(width.toFloat(), height.toFloat()); canvas.rotate(180f) }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
            val padX = width * 0.12f; val padY = height * 0.05f
            dx = (width - 2 * padX) / (COLS - 1); dy = (height - 2 * padY) / (ROWS - 1)
            ox = padX; oy = padY

            // 公路（细线）：横竖普通相邻 + 行营斜线
            for (r in 0 until ROWS) for (cc in 0 until COLS) {
                // 向右
                if (cc + 1 < COLS) {
                    if (!JunqiRules.isRailEdge(r, cc, r, cc + 1))
                        canvas.drawLine(px(cc), py(r), px(cc + 1), py(r), roadPaint)
                }
                // 向下
                if (r + 1 < ROWS) {
                    val nr = r + 1
                    val connected = !(r == 5 && (cc == 1 || cc == 3))
                    if (connected && !JunqiRules.isRailEdge(r, cc, nr, cc))
                        canvas.drawLine(px(cc), py(r), px(cc), py(nr), roadPaint)
                }
                // 行营四个斜角
                if (JunqiRules.isCamp(r, cc)) {
                    for (dr in intArrayOf(-1, 1)) for (dc in intArrayOf(-1, 1)) {
                        val nr = r + dr; val nc = cc + dc
                        if (JunqiRules.inBoard(nr, nc))
                            canvas.drawLine(px(cc), py(r), px(nc), py(nr), roadPaint)
                    }
                }
            }
            // 铁路（粗线）
            for (r in 0 until ROWS) for (cc in 0 until COLS) {
                if (cc + 1 < COLS && JunqiRules.isRailEdge(r, cc, r, cc + 1))
                    canvas.drawLine(px(cc), py(r), px(cc + 1), py(r), railPaint)
                if (r + 1 < ROWS && JunqiRules.isRailEdge(r, cc, r + 1, cc))
                    canvas.drawLine(px(cc), py(r), px(cc), py(r + 1), railPaint)
            }
            // 点位、行营圆圈、大本营方框
            for (r in 0 until ROWS) for (cc in 0 until COLS) {
                val x = px(cc); val y = py(r)
                val i = JunqiRules.idx(r, cc)
                if (JunqiRules.isCamp(i)) {
                    canvas.drawCircle(x, y, minOf(dx, dy) * 0.48f, pointPaint)
                    canvas.drawCircle(x, y, minOf(dx, dy) * 0.48f, markPaint)
                } else if (JunqiRules.isHQ(i)) {
                    val hw = dx * 0.42f; val hh = dy * 0.38f
                    canvas.drawRoundRect(RectF(x - hw, y - hh, x + hw, y + hh), 8f, 8f, pointPaint)
                    canvas.drawRoundRect(RectF(x - hw, y - hh, x + hw, y + hh), 8f, 8f, markPaint)
                } else {
                    canvas.drawCircle(x, y, minOf(dx, dy) * 0.32f, pointPaint)
                    canvas.drawCircle(x, y, minOf(dx, dy) * 0.32f, markPaint)
                }
            }
            // 棋子
            for (i in 0 until N) {
                val code = board[i]
                if (code == 0) continue
                val r = i / COLS; val cc = i % COLS
                val x = px(cc); val y = py(r)
                val hw = dx * 0.40f; val hh = dy * 0.36f
                if (i == lastFrom || i == lastTo) {
                    canvas.drawRoundRect(RectF(x - hw * 1.08f, y - hh * 1.12f, x + hw * 1.08f, y + hh * 1.12f), 10f, 10f, lastPaint)
                }
                val showFace = faceUp(i, code)
                if (showFace) {
                    val fill = if (JunqiRules.side(code) == 1) redPaint else blackPaint
                    canvas.drawRoundRect(RectF(x - hw, y - hh, x + hw, y + hh), 10f, 10f, fill)
                } else {
                    canvas.drawRoundRect(RectF(x - hw, y - hh, x + hw, y + hh), 10f, 10f, hiddenPaint)
                    canvas.drawRoundRect(RectF(x - hw, y - hh, x + hw, y + hh), 10f, 10f, hiddenBorder)
                }
                if (i == selected) canvas.drawRoundRect(RectF(x - hw * 1.12f, y - hh * 1.16f, x + hw * 1.12f, y + hh * 1.16f), 12f, 12f, selPaint)
                if (i == hintFrom || i == hintTo) {
                    canvas.drawRoundRect(RectF(x - hw * 1.18f, y - hh * 1.22f, x + hw * 1.18f, y + hh * 1.22f), 12f, 12f, hintPaint)
                }
                if (showFace) {
                    val eng = I18n.isEnglish(this@JunqiActivity)
                    val label = if (eng) namesEn[JunqiRules.abs(code)] else names[JunqiRules.abs(code)]
                    textPaint.textSize = minOf(dx * 0.26f, dy * 0.48f)
                    if (eng) {
                        val maxW = hw * 1.82f
                        val tw = textPaint.measureText(label)
                        if (tw > maxW) textPaint.textSize *= maxW / tw
                    }
                    canvas.drawText(label, x, y + textPaint.textSize * 0.35f, textPaint)
                } else {
                    hiddenTextPaint.textSize = minOf(dx * 0.30f, dy * 0.52f)
                    val hiddenLabel = if (I18n.isEnglish(this@JunqiActivity)) "?" else "军"
                    canvas.drawText(hiddenLabel, x, y + hiddenTextPaint.textSize * 0.35f, hiddenTextPaint)
                }
            }
            // 提示空目标时也画出标记
            if (hintTo >= 0 && board[hintTo] == 0) {
                val r = hintTo / COLS; val cc = hintTo % COLS
                val x = px(cc); val y = py(r)
                val hw = dx * 0.40f; val hh = dy * 0.36f
                canvas.drawRoundRect(RectF(x - hw * 1.18f, y - hh * 1.22f, x + hw * 1.18f, y + hh * 1.22f), 12f, 12f, hintPaint)
            }
            canvas.restore()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (event.action == MotionEvent.ACTION_DOWN) {
                val tx = if (flipped) width - event.x else event.x
                val ty = if (flipped) height - event.y else event.y
                var best = -1; var bestD = Float.MAX_VALUE
                for (i in 0 until N) {
                    val r = i / COLS; val cc = i % COLS
                    val dxx = tx - px(cc); val dyy = ty - py(r)
                    val d2 = dxx * dxx + dyy * dyy
                    if (d2 < bestD) { bestD = d2; best = i }
                }
                if (best >= 0 && bestD < (minOf(dx, dy) * 0.75f) * (minOf(dx, dy) * 0.75f)) onTap(best)
            }
            return true
        }
    }
}