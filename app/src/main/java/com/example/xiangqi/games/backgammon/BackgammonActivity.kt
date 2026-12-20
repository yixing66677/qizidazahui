package com.example.xiangqi.games.backgammon

import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.MenuAction
import com.example.xiangqi.OptionRow
import com.example.xiangqi.R
import com.example.xiangqi.core.GameSaves
import com.example.xiangqi.core.GameStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 双陆棋对局页：支持人机对战（选先后手/执色）与双人同机，完整双骰/豹子、倍投、计分、悔棋/提示/存盘。 */
class BackgammonActivity : AppCompatActivity() {

    private lateinit var boardView: BackgammonBoardView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var btnUndo: TextView
    private lateinit var btnHint: TextView
    private lateinit var btnRoll: TextView
    private lateinit var btnDouble: TextView
    private lateinit var tvTitle: TextView
    private lateinit var thinkingIndicator: View
    private lateinit var dialogs: DialogManager
    private val game = BackgammonGame()
    private var busy = false
    private var generation = 0
    private var selected: Int? = null
    private var targets: Set<Int> = emptySet()
    private var undoSnapshot: String? = null
    /** 当前对局设置：双人同机 / 人机模式下玩家执色（0 白先手，1 黑后手）。 */
    private var twoPlayer = false
    private var humanColor = 0
    private val prefs by lazy { getSharedPreferences("backgammon_prefs", MODE_PRIVATE) }

    private fun isHumanTurn(side: Int): Boolean = twoPlayer || side == humanColor
    private fun aiSide(): Int = 1 - humanColor
    private fun colorName(side: Int): String = if (side == 0) "白方" else "黑方"
    private fun sideName(side: Int): String = when {
        twoPlayer -> if (side == 0) "白方玩家" else "黑方玩家"
        side == humanColor -> "你"
        else -> "电脑"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_backgammon)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        boardView = findViewById(R.id.boardView)
        overlayContainer = findViewById(R.id.overlayContainer)
        btnUndo = findViewById(R.id.btnUndo)
        btnHint = findViewById(R.id.btnHint)
        btnRoll = findViewById(R.id.btnRoll)
        btnDouble = findViewById(R.id.btnDouble)
        tvTitle = findViewById(R.id.tvTitle)
        thinkingIndicator = findViewById(R.id.thinkingIndicator)
        dialogs = DialogManager(this, overlayContainer)
        overlayContainer.isClickable = true
        overlayContainer.setOnClickListener { dialogs.back() }

        twoPlayer = prefs.getBoolean("two_player", false)
        humanColor = prefs.getInt("human_color", 0).coerceIn(0, 1)
        boardView.flipped = prefs.getBoolean("flipped", false)
        boardView.game = game
        boardView.onPointTap = { idx -> onTap(idx) }

        val saved = GameStore.get(this, "backgammon")
        if (saved == null || !game.loadState(saved)) game.reset()
        if (game.winner != 0) game.reset()

        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showNewGameConfig() }
        btnUndo.setOnClickListener { onUndo() }
        btnHint.setOnClickListener { onHint() }
        btnRoll.setOnClickListener { onRollClick() }
        btnDouble.setOnClickListener { onDoubleClick() }
        findViewById<TextView>(R.id.btnMenu).setOnClickListener {
            if (dialogs.topIsMenu()) dialogs.back() else dialogs.showMenuPanel(
                hidden = setOf(MenuAction.SETUP, MenuAction.RECORD, MenuAction.SYSTEM)
            ) { action ->
                when (action) {
                    MenuAction.FLIP -> {
                        boardView.flipped = !boardView.flipped
                        prefs.edit().putBoolean("flipped", boardView.flipped).apply()
                        boardView.invalidate()
                        toast(if (boardView.flipped) "已翻转棋盘（黑方视角）" else "已翻转棋盘（白方视角）")
                    }
                    MenuAction.SAVE -> {
                        val name = GameSaves.save(this, "backgammon", game.saveState())
                        toast("已保存对局：$name")
                    }
                    MenuAction.LOAD -> doLoadGame()
                    MenuAction.ABOUT -> dialogs.showTextPanel("软件信息",
                        "双陆棋（Backgammon）\n对战模式：人机对战可选我先手执白 / 我后手执黑；也可双人同机轮流操作\n15 枚棋子、双骰/豹子四步、进牢、吃子、回子、离盘\n倍投骰子（初始 1×，最高 ${BackgammonGame.MAX_CUBE}×，双人模式由对手选择接/弃）\n计分：普通 1×、Gammon 2×、Backgammon 3×，再乘倍投值；弃牌按当前倍投值结算\nAI：内置局面评估 AI（同时决定是否加倍/接加倍）")
                    MenuAction.EXIT -> finishAffinity()
                    else -> Unit
                }
            }
        }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        updateUi()
        startTurnControl()
    }

    /** 回合开始控制：人类等待按“掷骰”（期间可加倍）；电脑自动掷骰并走完所有骰子。 */
    private fun showNewGameConfig() {
        val rows = listOf(
            OptionRow("对战模式", listOf("人机对战", "双人同机"), if (twoPlayer) 1 else 0),
            OptionRow("我方先后手", listOf("我先手（执白）", "我后手（执黑）"), if (twoPlayer) 0 else humanColor)
        )
        dialogs.showOptionPanel("双陆棋新局", rows) { sel ->
            val newTwo = sel[0].index == 1
            val newColor = if (newTwo) 0 else sel[1].index.coerceIn(0, 1)
            twoPlayer = newTwo
            humanColor = newColor
            boardView.flipped = !twoPlayer && humanColor == 1
            prefs.edit()
                .putBoolean("two_player", twoPlayer)
                .putInt("human_color", humanColor)
                .putBoolean("flipped", boardView.flipped)
                .apply()
            startNewGame()
            toast(
                when {
                    twoPlayer -> "双人同机：白方先手，双方轮流操作"
                    humanColor == 0 -> "人机对战：你执白先手"
                    else -> "人机对战：你执黑后手，电脑先走"
                }
            )
        }
    }

    private fun startNewGame() {
        generation++
        busy = false
        thinkingIndicator.visibility = View.GONE
        selected = null
        targets = emptySet()
        undoSnapshot = null
        clearSelection()
        game.reset()
        persist()
        updateUi()
        startTurnControl()
    }

    private fun doLoadGame() {
        val list = GameSaves.list(this, "backgammon")
        if (list.isEmpty()) { toast("暂无已保存的棋局"); return }
        dialogs.showListPanel(getString(R.string.menu_load), list) { id ->
            val s = GameSaves.load(this, "backgammon", id)
            if (s != null && game.loadState(s)) {
                generation++
                busy = false
                thinkingIndicator.visibility = View.GONE
                selected = null
                targets = emptySet()
                undoSnapshot = null
                clearSelection()
                persist()
                updateUi()
                toast("已载入棋局")
                startTurnControl()
            } else toast("载入失败")
        }
    }

    private fun startTurnControl() {
        if (game.winner != 0) { showWinner(); return }
        // 读档等边界：骰子已掷但当前方无任何合法着法，剩余骰子作废并换手
        if (game.dice.isNotEmpty() && game.legalTurnMoves().isEmpty()) {
            val cur = game.turn
            toast("${sideName(cur)}剩余骰子无合法走法，作废并换${sideName(1 - cur)}")
            game.switchTurn()
            persist(); updateUi()
            startTurnControl()
            return
        }
        if (isHumanTurn(game.turn)) {
            if (game.dice.isEmpty()) undoSnapshot = game.saveState()
            persist(); updateUi()
        } else {
            lifecycleScope.launch { runAiTurn(generation) }
        }
    }

    private fun onRollClick() {
        if (busy || game.winner != 0 || !isHumanTurn(game.turn)) return
        if (game.dice.isNotEmpty()) { toast("请先把当前骰子走完"); return }
        game.rollDice()
        if (game.legalTurnMoves().isEmpty()) {
            val cur = game.turn
            toast("${sideName(cur)}无合法着法，剩余骰子作废，换${sideName(1 - cur)}")
            game.switchTurn()
            persist(); updateUi()
            startTurnControl()
            return
        }
        persist(); updateUi()
    }

    private fun onDoubleClick() {
        if (busy || game.winner != 0 || !isHumanTurn(game.turn)) return
        val side = game.turn
        if (!game.canOfferDouble(side)) {
            toast("现在不能加倍（需轮到你、尚未掷骰，且倍投骰居中或归你所有）")
            return
        }
        val target = game.cubeValue * 2
        val opp = 1 - side
        if (twoPlayer) {
            val rows = listOf(OptionRow("${sideName(opp)}是否接受加倍（${game.cubeValue}× → ${target}×）？", listOf("接受", "放弃"), 0))
            dialogs.showOptionPanel("加倍", rows) { sel ->
                if (sel[0].index == 0) {
                    game.acceptDouble(side)
                    undoSnapshot = game.saveState()
                    toast("${sideName(opp)}接受加倍：倍投变为 ${target} 倍（归${colorName(opp)}所有）")
                    persist(); updateUi()
                } else {
                    game.declineDouble(side)
                    persist(); updateUi(); showWinner()
                }
            }
            return
        }
        val ai = aiSide()
        if (game.aiShouldAcceptDouble(ai)) {
            game.acceptDouble(side)
            undoSnapshot = game.saveState()
            toast("电脑接受加倍：倍投变为 ${target} 倍（归电脑所有）")
            persist(); updateUi()
        } else {
            game.declineDouble(side)
            persist(); updateUi(); showWinner()
        }
    }

    private fun showAiDoubleOffer(gen: Int) {
        val ai = aiSide()
        val target = game.cubeValue * 2
        val rows = listOf(OptionRow("电脑提出加倍（${game.cubeValue}× → ${target}×），是否接受？", listOf("接受", "放弃"), 0))
        dialogs.showOptionPanel("加倍", rows) { sel ->
            if (gen != generation) return@showOptionPanel
            if (sel[0].index == 0) {
                game.acceptDouble(ai)
                toast("你接受加倍：倍投变为 ${target} 倍（归你所有）")
                persist(); updateUi()
                lifecycleScope.launch { runAiTurn(gen) }
            } else {
                game.declineDouble(ai)
                persist(); updateUi(); showWinner()
            }
        }
    }

    private suspend fun runAiTurn(gen: Int) {
        val ai = aiSide()
        if (gen != generation || game.winner != 0 || game.turn != ai) return
        setBusy(true)
        while (gen == generation && game.winner == 0 && game.turn == ai) {
            if (game.dice.isEmpty()) {
                if (game.aiShouldDouble(ai)) {
                    setBusy(false)
                    showAiDoubleOffer(gen)
                    return
                }
                game.rollDice()
                if (game.legalTurnMoves().isEmpty()) {
                    toast("电脑无合法着法，剩余骰子作废，换${sideName(humanColor)}")
                    game.switchTurn(); break
                }
                persist(); updateUi()
            }
            val snapForAi = game.saveState()
            val mv = withContext(Dispatchers.Default) {
                // 在独立副本上搜索，避免电脑思考时用户点新局/读档导致后台线程覆盖当前棋盘
                BackgammonGame().also { it.loadState(snapForAi) }.aiBestMove(ai)
            }
            if (gen != generation) return
            if (mv == null) {
                toast("电脑剩余骰子无法使用，作废并换${sideName(humanColor)}")
                game.switchTurn(); break
            }
            game.applyMove(mv)
            persist(); updateUi()
            if (game.winner != 0) break
            if (game.legalTurnMoves().isEmpty()) {
                if (game.dice.isNotEmpty()) toast("电脑剩余骰子无法使用，作废并换${sideName(humanColor)}")
                game.switchTurn(); break
            }
        }
        if (gen != generation) return
        setBusy(false)
        if (game.winner != 0) { showWinner(); return }
        persist(); updateUi()
        if (isHumanTurn(game.turn)) startTurnControl()
    }

    private fun onTap(idx: Int) {
        if (busy || game.winner != 0 || !isHumanTurn(game.turn)) return
        if (game.dice.isEmpty()) { toast("请先按「掷骰」"); return }
        val side = game.turn
        val sel = selected
        if (sel != null && targets.contains(idx)) {
            val mv = game.legalTurnMoves().firstOrNull { it.from == sel && it.to == idx }
            if (mv != null) {
                selected = null; targets = emptySet()
                clearSelection()
                game.applyMove(mv)
                persist(); updateUi()
                if (game.winner != 0) { showWinner(); return }
                if (game.legalTurnMoves().isEmpty()) {
                    val hadDice = game.dice.isNotEmpty()
                    game.switchTurn()
                    if (hadDice) toast("${sideName(side)}剩余骰子无合法走法，作废并换${sideName(game.turn)}")
                    persist(); updateUi(); startTurnControl()
                } else updateUi()
                return
            }
        }
        if (idx == -1) {
            if (game.barOf(side) > 0) selectSource(-1) else clearSelection()
            return
        }
        if (idx == 24) return
        if (idx in 0..23 && game.barOf(side) == 0 && game.sideCount(side, idx) > 0) {
            if (selected == idx) clearSelection() else selectSource(idx)
        } else clearSelection()
    }

    private fun selectSource(src: Int) {
        selected = src
        targets = game.legalTurnMoves().filter { it.from == src }.map { it.to }.toSet()
        boardView.selected = selected
        boardView.targets = targets
        boardView.invalidate()
        if (targets.isEmpty()) toast("该棋子当前无法移动")
    }

    private fun clearSelection() {
        selected = null; targets = emptySet()
        boardView.selected = null; boardView.targets = emptySet()
        boardView.invalidate()
    }

    private fun onUndo() {
        if (busy) return
        val snap = undoSnapshot
        if (snap == null) { toast("没有可悔棋的着法"); return }
        if (game.loadState(snap)) {
            clearSelection()
            persist(); updateUi()
            toast("已悔棋")
        }
    }

    private fun onHint() {
        if (busy || game.winner != 0 || !isHumanTurn(game.turn) || game.dice.isEmpty()) return
        val side = game.turn
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            val snap = game.saveState()
            val mv = withContext(Dispatchers.Default) {
                BackgammonGame().also { it.loadState(snap) }.aiBestMove(side)
            }
            if (gen != generation) return@launch
            setBusy(false)
            if (mv == null) { toast("暂时没有可提示的合法着法"); return@launch }
            selectSource(mv.from)
            val fromName = if (mv.from == -1) "牢房" else pointName(mv.from)
            val toName = if (mv.to == 24) "离盘" else pointName(mv.to)
            toast("提示：$fromName → $toName（骰子 ${mv.die}）")
        }
    }

    private fun pointName(i: Int): String = (i + 1).toString()

    private fun updateUi() {
        boardView.game = game
        boardView.selected = selected
        boardView.targets = targets
        boardView.invalidate()
        val humanTurn = isHumanTurn(game.turn) && game.winner == 0
        val turnText = if (twoPlayer) {
            "${colorName(game.turn)}（${if (game.turn == 0) "先手" else "后手"}）"
        } else {
            "${colorName(game.turn)}（${sideName(game.turn)}）"
        }
        val diceText = if (game.dice.isEmpty()) "未掷" else game.dice.joinToString(" ")
        val ownerText = when (game.cubeOwner) {
            -1 -> "居中"
            else -> if (twoPlayer) "归${colorName(game.cubeOwner)}"
            else if (game.cubeOwner == humanColor) "归你" else "归电脑"
        }
        tvTitle.text = "双陆棋 · $turnText · 骰子 $diceText · 倍投 ${game.cubeValue}×（$ownerText）"
        btnUndo.isEnabled = undoSnapshot != null && !busy
        btnHint.isEnabled = !busy && humanTurn && game.dice.isNotEmpty()
        btnRoll.isEnabled = !busy && humanTurn && game.dice.isEmpty()
        btnDouble.isEnabled = !busy && humanTurn && game.canOfferDouble(game.turn)
    }

    private fun setBusy(b: Boolean) {
        busy = b
        thinkingIndicator.visibility = if (b) View.VISIBLE else View.GONE
        updateUi()
    }

    private fun showWinner() {
        val w = game.winner - 1
        val who = when {
            twoPlayer -> "${colorName(w)}玩家"
            w == humanColor -> "你（${colorName(w)}）"
            else -> "电脑（${colorName(w)}）"
        }
        toast("${who}获胜！${game.winKindName()}，得分 ${game.winPoints()}")
        updateUi()
    }

    private fun persist() = GameStore.put(this, "backgammon", game.saveState())
    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}