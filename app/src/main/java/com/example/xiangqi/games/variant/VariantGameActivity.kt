package com.example.xiangqi.games.variant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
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
import com.example.xiangqi.core.engine.EngineProcess
import com.example.xiangqi.core.engine.PlayLevel
import com.example.xiangqi.core.engine.UciEngine
import kotlinx.coroutines.launch

/**
 * 通用 Fairy-Stockfish 变体对局界面。
 * 棋盘状态、合法着法全部由 Fairy-Stockfish 引擎给出（FEN + go perft 1）。
 */
class VariantGameActivity : AppCompatActivity() {

    private data class DropMove(val token: String, val square: String)

    private lateinit var spec: VariantSpec
    private lateinit var boardView: VariantBoardView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var btnUndo: TextView
    private lateinit var thinkingIndicator: View
    private lateinit var tvInfo: TextView
    private lateinit var pocketBar: LinearLayout
    private lateinit var dialogs: DialogManager
    private lateinit var engine: UciEngine

    private val history = ArrayList<String>()
    private var legal: List<String> = emptyList()
    private var fen: String = ""
    private var endText: String = ""
    private var p1Computer = false
    private var p2Computer = true
    private var selectedDrop: String? = null
    private var pendingCands: List<String> = emptyList()
    private var choiceCands: List<String> = emptyList()
    private var busy = false
    private var generation = 0

    private val storeKey: String get() = "variant_${spec.id}"
    private val moveRegex = Regex("^([a-z]\\d{1,2})([a-z]\\d{1,2})(.*)$")
    private val dropRegex = Regex("^(\\+?[A-Za-z])@([a-z]\\d{1,2})$")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sp = FairyVariants.find(intent.getStringExtra(EXTRA_VARIANT_ID))
        if (sp == null) { finish(); return }
        spec = sp
        setContentView(R.layout.activity_variant)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        boardView = findViewById(R.id.boardView)
        overlayContainer = findViewById(R.id.overlayContainer)
        btnUndo = findViewById(R.id.btnUndo)
        thinkingIndicator = findViewById(R.id.thinkingIndicator)
        tvInfo = findViewById(R.id.tvVariantInfo)
        pocketBar = findViewById(R.id.pocketBar)
        boardView.variantId = spec.id
        boardView.useKanji = VariantPieceStyles.useKanji(spec.id)

        engine = UciEngine(
            applicationContext,
            EngineProcess("libfairy.so", emptyList(), "variant_${spec.id}"),
            variant = spec.uciVariant,
            logTag = "FairyEngine",
            moveHistoryMode = true,
            remoteEngine = "fairy"
        )
        dialogs = DialogManager(this, overlayContainer)
        overlayContainer.isClickable = true
        overlayContainer.setOnClickListener { dialogs.back() }
        boardView.onSquareTap = { r, c -> onSquareTap(r, c) }

        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfigDialog(true) }
        findViewById<TextView>(R.id.btnSettings).setOnClickListener { showConfigDialog(false) }
        btnUndo.setOnClickListener { onUndo() }
        findViewById<TextView>(R.id.btnMenu).setOnClickListener {
            if (dialogs.topIsMenu()) dialogs.back() else dialogs.showMenuPanel { handleMenuAction(it) }
        }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }

        val saved = GameStore.get(this, storeKey)
        if (saved == null || !restoreState(saved)) {
            history.clear()
            p1Computer = false
            p2Computer = true
        }
        tvInfo.text = "${spec.name} · 启动引擎中…"

        lifecycleScope.launch {
            engine.start()
            syncAndContinue(generation)
        }
    }

    // ---------------- 引擎同步 ----------------

    private fun turnChar(): Char =
        fen.split(" ").getOrElse(1) { "w" }.firstOrNull()?.takeIf { it == 'w' || it == 'b' } ?: 'w'

    private fun isComputerTurn(): Boolean {
        val t = turnChar()
        return if (t == 'w') p1Computer else p2Computer
    }

    private fun sideName(t: Char): String = if (t == 'w') "先手" else "后手"

    private suspend fun syncAndContinue(gen: Int, rollbackLast: Boolean = false) {
        if (gen != generation) return
        setBusy(true)
        if (!engine.isRunning()) engine.start()
        if (gen != generation) return
        val f = engine.getFen(history)
        if (gen != generation) return
        if (f == null) {
            if (rollbackLast) {
                history.removeLastOrNull(); persistState()
                toast("引擎解析新局面失败，已撤销该步")
                syncAndContinue(gen)
            } else if (history.isNotEmpty() && !engine.isUsingRemote()) {
                history.clear(); persistState()
                toast("旧进度无法解析，已开始新局")
                syncAndContinue(gen)
            } else {
                setBusy(false)
                toast(if (engine.isUsingRemote()) "后端推理服务无响应，已保留当前进度" else "引擎未就绪，请稍后重试")
            }
            return
        }
        val lm = engine.legalMoves(history)
        if (gen != generation) return
        if (lm == null) {
            if (rollbackLast) {
                history.removeLastOrNull(); persistState()
                toast("引擎读取合法着法失败，已撤销该步")
                syncAndContinue(gen)
            } else if (history.isNotEmpty() && !engine.isUsingRemote()) {
                history.clear(); persistState()
                toast("旧进度无法解析，已开始新局")
                syncAndContinue(gen)
            } else {
                setBusy(false)
                toast(if (engine.isUsingRemote()) "后端推理服务无响应，已保留当前进度" else "引擎读取合法着法失败，请稍后重试")
            }
            return
        }
        fen = f
        val earlyEnd = VariantTerminalRules.immediateResult(spec.id, f)
        legal = if (earlyEnd != null) emptyList() else lm
        endText = earlyEnd ?: if (legal.isEmpty()) describeTerminal() else ""
        boardView.selected = null
        boardView.targets = emptySet()
        selectedDrop = null
        pendingCands = emptyList()
        choiceCands = emptyList()
        render()
        setBusy(false)
        if (legal.isEmpty()) {
            toast(endText.ifBlank { "无合法着法，对局结束" })
            return
        }
        if (isComputerTurn()) runComputerLoop(gen)
    }

    /** Shatar 用引擎分值细分终局；末日象棋/苦难象棋/斯巴达/共治象棋用将军探测与引擎分值区分将死与困毙；其余按 FEN 给出胜因。 */
    private suspend fun describeTerminal(): String {
        if (spec.id == "shatar") {
            if (ShatarEndRules.isLoneKingPosition(fen)) return ShatarEndRules.describe(fen, turnChar(), null, null)
            val probe = engine.terminalInfo(history)
            return ShatarEndRules.describe(fen, turnChar(), probe?.score, probe?.checkers)
        }
        if (spec.id == "armageddon" || spec.id == "misere" || spec.id == "spartan" ||
            spec.id == "coregal" || spec.id == "petrified") {
            val probe = engine.terminalInfo(history)
            val inCheck = probe?.let { !it.checkers.isNullOrBlank() }
            return VariantTerminalRules.describeTerminal(spec.id, fen, inCheck, probe?.score)
                ?: "无合法着法，对局结束"
        }
        return VariantTerminalRules.describeTerminal(spec.id, fen) ?: "无合法着法，对局结束"
    }

    private suspend fun runComputerLoop(gen: Int) {
        if (gen != generation) return
        setBusy(true)
        while (gen == generation) {
            if (!isComputerTurn()) break
            if (legal.isEmpty()) break
            val mv = engine.think(history.joinToString(" "), PlayLevel.MoveTime(1500L))
            if (gen != generation) break
            if (mv.isNullOrBlank() || mv.startsWith("(")) {
                toast("引擎未返回走法")
                break
            }
            if (mv !in legal) {
                toast("引擎着法不在合法列表：$mv")
                break
            }
            history.add(mv)
            persistState()
            val f = engine.getFen(history)
            if (gen != generation) break
            if (f == null) {
                history.removeLastOrNull(); persistState()
                toast("引擎解析新局面失败")
                break
            }
            val lm = engine.legalMoves(history)
            if (gen != generation) break
            if (lm == null) {
                history.removeLastOrNull(); persistState()
                toast("引擎读取合法着法失败")
                break
            }
            fen = f
            val earlyEnd = VariantTerminalRules.immediateResult(spec.id, f)
            legal = if (earlyEnd != null) emptyList() else lm
            endText = earlyEnd ?: if (legal.isEmpty()) describeTerminal() else ""
            clearInteraction(rebuildPocket = false)
            render()
            if (legal.isEmpty()) {
                toast(endText.ifBlank { "无合法着法，对局结束" })
                break
            }
        }
        if (gen == generation) setBusy(false)
    }

    // ---------------- 着法解析 ----------------

    private fun squareToRC(sq: String): Pair<Int, Int>? {
        if (sq.length < 2) return null
        val c = sq[0] - 'a'
        val rank = sq.substring(1).toIntOrNull() ?: return null
        val r = boardView.rows - rank
        if (c !in 0 until boardView.cols || r !in 0 until boardView.rows) return null
        return r to c
    }

    private fun rcToSquare(r: Int, c: Int): String? {
        if (c !in 0 until boardView.cols || r !in 0 until boardView.rows) return null
        val rank = boardView.rows - r
        return "${'a' + c}$rank"
    }

    private fun moveFrom(m: String): String? = moveRegex.matchEntire(m.substringBefore(','))?.groupValues?.get(1)

    private fun moveTo(m: String): String? = moveRegex.matchEntire(m.substringBefore(','))?.groupValues?.get(2)

    private fun moveSuffix(m: String): String {
        if (m.contains('@')) return ""
        return moveRegex.matchEntire(m.substringBefore(','))?.groupValues?.get(3) ?: ""
    }

    private fun parseDrop(m: String): DropMove? {
        val g = dropRegex.matchEntire(m) ?: return null
        return DropMove(g.groupValues[1], g.groupValues[2])
    }

    /** 停着一手：美式翻转棋、Ataxx、将棋类憋局等引擎用“起点=终点”表示（升变后缀不能算停着）。 */
    private fun isPassMove(m: String): Boolean = VariantPieceStyles.isPassMove(m)

    /** 复合着法（如亚马逊放箭、鸭子移鸭、隔离放障碍）第二段的目标格。 */
    private fun compoundSecondTo(m: String): String? {
        val seg = m.split(',').getOrNull(1)?.trim() ?: return null
        Regex("^[a-z]\\d{1,2}([a-z]\\d{1,2})").find(seg)?.let { return it.groupValues[1] }
        parseDrop(seg)?.let { return it.square }
        return null
    }

    /** 把易位着法的 UCI 终点（车格）转换为玩家看到的王终点格。 */
    private fun castlingDisplaySquare(mv: String): String? {
        if (mv.contains(',') || mv.contains('@') || moveSuffix(mv).isNotEmpty()) return null
        val from = moveFrom(mv) ?: return null
        val to = moveTo(mv) ?: return null
        val fr = squareToRC(from) ?: return null
        val tr = squareToRC(to) ?: return null
        if (fr.first != tr.first) return null
        val piece = boardView.pieceAt(fr.first, fr.second)?.uppercase() ?: return null
        if (piece != "K") return null
        val dc = tr.second - fr.second
        if (kotlin.math.abs(dc) <= 1) return null
        val (queenFile, kingFile) = VariantPieceStyles.castlingFiles(spec.id)
        val destFile = if (dc > 0) kingFile else queenFile
        if (destFile !in 0 until boardView.cols) return null
        return "${'a' + destFile}${from.substring(1)}"
    }

    /** 棋盘点击时应显示的落点（易位显示王的目标格、空降显示落点、普通走法显示落点）。 */
    private fun targetSquareForUi(mv: String): String? {
        castlingDisplaySquare(mv)?.let { return it }
        parseDrop(mv)?.let { return it.square }
        return moveTo(mv)
    }

    private fun clearInteraction(rebuildPocket: Boolean = true) {
        boardView.selected = null
        boardView.targets = emptySet()
        pendingCands = emptyList()
        selectedDrop = null
        val hadChoice = choiceCands.isNotEmpty()
        choiceCands = emptyList()
        boardView.invalidate()
        if (rebuildPocket && hadChoice) rebuildPocketBar()
    }

    private fun selectSquare(row: Int, col: Int): Boolean {
        val sq = rcToSquare(row, col) ?: return false
        val moves = legal.filter { moveFrom(it) == sq && !isPassMove(it) }
        // Ataxx 点击己方棋子时，同时高亮其相邻一格的“复制/克隆”落点（引擎以 drop 着法表示）
        val cloneTargets = if (spec.id == "ataxx" && isOwnAtaxxPiece(row, col)) {
            legal.mapNotNull { parseDrop(it) }.filter { d ->
                val rc = squareToRC(d.square) ?: return@filter false
                val dr = kotlin.math.abs(rc.first - row)
                val dc = kotlin.math.abs(rc.second - col)
                dr <= 1 && dc <= 1 && dr + dc > 0
            }.mapNotNull { squareToRC(it.square) }.toSet()
        } else emptySet()
        if (moves.isEmpty() && cloneTargets.isEmpty()) {
            updateInfoText()
            return false
        }
        boardView.selected = row to col
        boardView.targets = moves.mapNotNull { mv ->
            targetSquareForUi(mv)?.let { squareToRC(it) }
        }.toSet() + cloneTargets
        boardView.invalidate()
        val stayPromo = moves.firstOrNull { moveFrom(it) == sq && moveTo(it) == sq && moveSuffix(it).isNotEmpty() }
        if (stayPromo != null) {
            tvInfo.text = "${spec.name} · 再次点击原格可${VariantPieceStyles.suffixLabelForMove(spec.id, stayPromo)}"
        } else {
            updateInfoText()
        }
        return true
    }

    private fun isOwnAtaxxPiece(row: Int, col: Int): Boolean {
        val piece = boardView.pieceAt(row, col)
        if (piece.isEmpty()) return false
        val ch = piece.last()
        return ch.uppercaseChar() == 'P' && ch.isUpperCase() == (turnChar() == 'w')
    }

    /** 从已选中的 Ataxx 棋子向相邻空格复制一枚，匹配引擎对应的 drop 着法。 */
    private fun findAtaxxClone(selRow: Int, selCol: Int, row: Int, col: Int): String? {
        if (spec.id != "ataxx" || !isOwnAtaxxPiece(selRow, selCol)) return null
        val dr = kotlin.math.abs(row - selRow)
        val dc = kotlin.math.abs(col - selCol)
        if (dr > 1 || dc > 1 || dr + dc == 0) return null
        val sq = rcToSquare(row, col) ?: return null
        return legal.firstOrNull { m ->
            val d = parseDrop(m) ?: return@firstOrNull false
            d.square == sq && d.token.lastOrNull()?.uppercaseChar() == 'P'
        }
    }

    private fun enterChoice(cands: List<String>) {
        choiceCands = cands.sortedBy { choiceOrder(it) }
        pendingCands = emptyList()
        val first = cands.firstOrNull() ?: return
        boardView.selected = moveFrom(first)?.let { squareToRC(it) }
        boardView.targets = moveTo(first)?.let { squareToRC(it) }?.let { setOf(it) } ?: emptySet()
        boardView.invalidate()
        rebuildPocketBar()
    }

    private fun choiceOrder(mv: String): Int {
        val s = moveSuffix(mv)
        val order = when (spec.id) {
            "seirawan", "shouse" -> listOf("", "q", "r", "b", "n", "h", "e", "+", "-")
            "kyoto", "micro" -> listOf("+", "-", "")
            else -> if (VariantPieceStyles.isShogiLike(spec.id)) listOf("+", "", "q", "r", "b", "n")
            else listOf("q", "r", "b", "n", "a", "c", "h", "e", "+", "-", "")
        }
        val idx = order.indexOf(s)
        return if (idx >= 0) idx else 50
    }

    // ---------------- 棋盘交互 ----------------

    private fun onSquareTap(row: Int, col: Int) {
        if (busy || fen.isEmpty() || legal.isEmpty()) return
        if (isComputerTurn()) return
        val sq = rcToSquare(row, col) ?: return

        if (choiceCands.isNotEmpty()) {
            // 玩家点了棋盘：取消升变/门控选择，再按正常点击处理
            clearInteraction()
        }

        if (pendingCands.isNotEmpty()) {
            // 同一个第二落点可能对应多个升变/翻转后缀（如鸭子棋升变后选鸭位），此时继续弹出走法选择
            val matches = pendingCands.filter { compoundSecondTo(it) == sq }
            pendingCands = emptyList()
            boardView.selected = null
            boardView.targets = emptySet()
            boardView.invalidate()
            when {
                matches.size == 1 -> applyMove(matches[0])
                matches.size > 1 -> enterChoice(matches)
                else -> updateInfoText()
            }
            return
        }

        val drop = selectedDrop
        if (drop != null) {
            val mv = legal.firstOrNull { m ->
                parseDrop(m)?.let { d -> d.token == drop && d.square == sq } == true
            }
            if (mv != null) {
                applyMove(mv)
            } else {
                selectedDrop = null
                boardView.selected = null
                boardView.targets = emptySet()
                boardView.invalidate()
                rebuildPocketBar()
                selectSquare(row, col)
            }
            return
        }

        val sel = boardView.selected
        if (sel != null) {
            val fromSq = rcToSquare(sel.first, sel.second)
            if (fromSq != null) {
                val clone = findAtaxxClone(sel.first, sel.second, row, col)
                if (clone != null) {
                    boardView.selected = null
                    boardView.targets = emptySet()
                    applyMove(clone)
                    return
                }
            }
            val cands = if (fromSq != null) legal.filter { moveFrom(it) == fromSq && moveTo(it) == sq && !isPassMove(it) } else emptyList()
            if (cands.isNotEmpty()) {
                val compound = cands.filter { compoundSecondTo(it) != null }
                if (compound.isNotEmpty()) {
                    val compoundTargets = compound.mapNotNull { compoundSecondTo(it) }.distinct()
                    if (compound.size == cands.size && compoundTargets.size > 1) {
                        pendingCands = compound
                        boardView.targets = compoundTargets.mapNotNull { squareToRC(it) }.toSet()
                        boardView.invalidate()
                        tvInfo.text = "${spec.name} · 请选择第二落点（封墙/射箭/放鸭等）"
                        return
                    }
                }
                if (cands.size == 1) {
                    boardView.selected = null
                    boardView.targets = emptySet()
                    applyMove(cands[0])
                    return
                }
                enterChoice(cands)
                return
            }
            // 王车易位：UCI 着法终点是车的位置，兼容点击王应到达的目标格
            if (fromSq != null && row == sel.first) {
                val castle = legal.firstOrNull { mv ->
                    moveFrom(mv) == fromSq && castlingDisplaySquare(mv) == sq
                }
                if (castle != null) {
                    boardView.selected = null
                    boardView.targets = emptySet()
                    applyMove(castle)
                    return
                }
            }
            if (sel == (row to col)) {
                boardView.selected = null
                boardView.targets = emptySet()
                boardView.invalidate()
                updateInfoText()
                return
            }
            boardView.selected = null
            boardView.targets = emptySet()
            boardView.invalidate()
            selectSquare(row, col)
            return
        }
        selectSquare(row, col)
    }

    private fun applyMove(mv: String) {
        endText = ""
        history.add(mv)
        boardView.selected = null
        boardView.targets = emptySet()
        selectedDrop = null
        pendingCands = emptyList()
        choiceCands = emptyList()
        persistState()
        val gen = generation
        lifecycleScope.launch { syncAndContinue(gen, rollbackLast = true) }
    }

    // ---------------- 弹窗 / 操作 ----------------

    private fun showConfigDialog(isNewGame: Boolean) {
        // 双人同机：双方都由棋手操作；人机对战：按“我方先后手”决定谁执白先走。
        val doubleHuman = !p1Computer && !p2Computer
        val humanSecond = !doubleHuman && p1Computer && !p2Computer
        val rows = listOf(
            OptionRow("对战模式", listOf("人机对战", "双人同机"), if (doubleHuman) 1 else 0),
            OptionRow("我方先后手", listOf("我先手（执白）", "我后手（执黑）"), if (humanSecond) 1 else 0)
        )
        dialogs.showOptionPanel(if (isNewGame) "新局" else "对局设置", rows) { sel ->
            val isDouble = sel[0].index == 1
            val iAmSecond = sel[1].index == 1
            // 设置确认后要重新同步局面；若 AI 正在思考，先取消本轮思考，避免与引擎调用并发。
            cancelThinking()
            if (isDouble) {
                p1Computer = false
                p2Computer = false
            } else {
                // 后手方（黑方）由电脑执子 ⇔ 我先手；先手方（白方）由电脑执子 ⇔ 我后手。
                p1Computer = iAmSecond
                p2Computer = !iAmSecond
            }
            if (isNewGame) {
                history.clear()
                fen = ""
                legal = emptyList()
                endText = ""
                clearInteraction(rebuildPocket = false)
                pocketBar.removeAllViews()
            }
            persistState()
            val gen = generation
            lifecycleScope.launch { syncAndContinue(gen) }
        }
    }

    private fun cancelThinking() {
        generation++
        if (busy) {
            engine.cancelThink()
            setBusy(false)
        }
    }

    private fun onUndo() {
        if (busy) return
        if (history.isEmpty()) { toast("没有可悔棋的着法"); return }
        history.removeAt(history.size - 1)
        if (!(p1Computer && p2Computer)) {
            while (history.isNotEmpty()) {
                val t = if (history.size % 2 == 0) 'w' else 'b'
                val comp = if (t == 'w') p1Computer else p2Computer
                if (!comp) break
                history.removeAt(history.size - 1)
            }
        }
        clearInteraction(rebuildPocket = false)
        persistState()
        val gen = generation
        lifecycleScope.launch { syncAndContinue(gen) }
    }

    private fun onHint() {
        if (fen.isEmpty()) { toast("引擎尚未就绪，请稍候"); return }
        if (isComputerTurn()) { toast("轮到电脑，无需提示"); return }
        if (busy) { toast("正在计算，请稍候"); return }
        if (legal.isEmpty()) { toast("当前没有合法着法"); return }
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            val mv = engine.think(history.joinToString(" "), PlayLevel.MoveTime(1200L))
            if (gen != generation) return@launch
            setBusy(false)
            if (mv.isNullOrBlank() || mv.startsWith("(")) { toast("引擎未返回提示"); return@launch }
            if (mv !in legal) { toast("引擎提示与当前局面不一致：$mv"); return@launch }
            toast("提示：${VariantPieceStyles.formatMoveForToast(spec.id, mv)}")
            clearInteraction(rebuildPocket = false)
            if (isPassMove(mv)) return@launch
            val dropSq = parseDrop(mv)?.square?.let { squareToRC(it) }
            val from = moveFrom(mv)?.let { squareToRC(it) }
            val castleSq = castlingDisplaySquare(mv)?.let { squareToRC(it) }
            val firstTo = moveTo(mv)?.let { squareToRC(it) }
            val second = compoundSecondTo(mv)?.let { squareToRC(it) }
            val highlight = when {
                castleSq != null -> setOfNotNull(castleSq)
                dropSq != null -> setOfNotNull(dropSq)
                second != null -> setOfNotNull(firstTo, second)
                else -> setOfNotNull(firstTo)
            }
            if (from != null) {
                boardView.selected = from
                boardView.targets = highlight
            } else {
                boardView.selected = null
                boardView.targets = highlight
            }
            boardView.invalidate()
        }
    }

    private fun handleMenuAction(action: MenuAction) {
        when (action) {
            MenuAction.FLIP -> {
                boardView.flipped = !boardView.flipped
                persistState()
                toast(if (boardView.flipped) "棋盘已翻转：黑方在下、白方在上" else "棋盘已恢复：白方在下、黑方在上")
            }
            MenuAction.SETUP -> {
                // 通用变体暂不做任意摆棋；这里作为快捷入口打开先后手/对战模式设置。
                showConfigDialog(false)
            }
            MenuAction.SYSTEM -> dialogs.showSystemSettingsPanel(
                engine.currentThreads(),
                Runtime.getRuntime().availableProcessors(),
                1,
                onPickThreads = { n ->
                    engine.setThreads(n)
                    lifecycleScope.launch {
                        setBusy(true)
                        engine.restart()
                        setBusy(false)
                        toast("线程数已设为 $n，引擎已重启生效")
                    }
                },
                onPickMultiPV = {},
                showMultiPV = false
            )
            MenuAction.SAVE -> {
                val name = GameSaves.save(this, storeKey, stateString())
                toast("已保存对局：$name")
            }
            MenuAction.LOAD -> doLoadGame()
            MenuAction.RECORD -> {
                val text = if (history.isEmpty()) "本局暂无走棋记录" else
                    history.mapIndexed { i, m ->
                        "${i + 1}. ${if (i % 2 == 0) "先手" else "后手"} ${VariantPieceStyles.formatMoveForToast(spec.id, m)}"
                    }.joinToString("\n")
                dialogs.showTextPanel(getString(R.string.menu_record), text)
            }
            MenuAction.ABOUT -> dialogs.showTextPanel(
                "软件信息",
                "${spec.name}\n规则：${spec.note}\n引擎：Fairy-Stockfish（UCI_Variant=${spec.uciVariant}）"
            )
            MenuAction.EXIT -> finishAffinity()
        }
    }

    private fun doLoadGame() {
        val list = GameSaves.list(this, storeKey)
        if (list.isEmpty()) { toast("暂无已保存的棋局"); return }
        dialogs.showListPanel(getString(R.string.menu_load), list) { id ->
            val s = GameSaves.load(this, storeKey, id)
            if (s != null && restoreState(s)) {
                cancelThinking()
                clearInteraction(rebuildPocket = false)
                persistState()
                toast("已载入棋局")
                val gen = generation
                lifecycleScope.launch { syncAndContinue(gen) }
            } else toast("载入失败")
        }
    }

    // ---------------- 渲染 / 持久化 ----------------

    private fun render() {
        boardView.setFen(fen)
        updateInfoText()
        rebuildPocketBar()
        btnUndo.isEnabled = history.isNotEmpty() && !busy
    }

    private fun updateInfoText() {
        val t = turnChar()
        val turnText = if (legal.isEmpty()) endText.ifBlank { "对局结束" } else "轮到${sideName(t)}（${if (isComputerTurn()) "电脑" else "棋手"}）"
        val tail = if (legal.isEmpty()) "Fairy-Stockfish" else VariantTerminalRules.checkCountSummary(spec.id, fen) ?: "Fairy-Stockfish"
        tvInfo.text = "${spec.name} · $turnText · $tail"
    }

    private fun pocketString(): String =
        fen.substringBefore(' ').substringAfter('[', "").substringBefore(']', "")

    private fun countPocket(pocket: String, token: String, whiteTurn: Boolean): Int =
        VariantPieceStyles.pocketCount(pocket, token, whiteTurn)

    private fun addPocketButton(text: String, onClick: (() -> Unit)?) {
        val d = resources.displayMetrics.density
        val btn = TextView(this).apply {
            this.text = text
            textSize = when {
                text.length <= 2 -> 17f
                text.length <= 4 -> 14f
                else -> 12f
            }
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            if (onClick != null) {
                setBackgroundResource(R.drawable.btn_action)
                setOnClickListener { onClick() }
            } else {
                setPadding((d * 6).toInt(), 0, (d * 6).toInt(), 0)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (d * 40).toInt()
            ).apply {
                minimumWidth = (d * 44).toInt()
                setMargins((d * 3).toInt(), 0, (d * 3).toInt(), 0)
            }
        }
        pocketBar.addView(btn)
    }

    private fun rebuildPocketBar() {
        pocketBar.removeAllViews()

        // 1) 多义着法选择（升变 / 不升变 / 门控 / 翻转）
        if (choiceCands.isNotEmpty()) {
            tvInfo.text = "${spec.name} · 请选择走法"
            val seen = HashSet<String>()
            for (mv in choiceCands) {
                val baseLabel = VariantPieceStyles.choiceLabelForMove(spec.id, mv)
                val text = if (seen.add(baseLabel)) baseLabel else "$baseLabel(${mv.takeLast(4)})"
                addPocketButton("  $text  ") {
                    if (busy || isComputerTurn()) return@addPocketButton
                    boardView.selected = null
                    boardView.targets = emptySet()
                    applyMove(mv)
                }
            }
            return
        }

        // 2) 停着一手（过）：Ataxx/黑白棋无子可走、将棋类长将憋局等
        val passMove = legal.firstOrNull { isPassMove(it) }
        if (passMove != null) {
            addPocketButton(" 停一手 ") {
                if (busy || isComputerTurn()) return@addPocketButton
                boardView.selected = null
                boardView.targets = emptySet()
                applyMove(passMove)
            }
        }

        // Ataxx 的一格复制直接在棋盘上点己方棋子后选相邻空格完成，不再显示“复制”口袋按钮
        if (spec.id == "ataxx") return

        // 3) 正常空降/摆放/复制按钮
        val activeDrops = LinkedHashSet<String>()
        for (m in legal) parseDrop(m)?.let { activeDrops.add(it.token) }
        val pocket = pocketString()
        val whiteTurn = turnChar() == 'w'
        if (activeDrops.isNotEmpty()) {
            for (token in activeDrops) {
                val base = VariantPieceStyles.dropLabel(spec.id, token)
                val count = countPocket(pocket, token, whiteTurn)
                val noCount = spec.id == "ataxx" || spec.id == "flipello" ||
                        spec.id == "flipello10" || spec.id == "flipersi"
                val label = if (noCount) base else if (count > 1) "${base}×${count}" else base
                addPocketButton(label) {
                    if (busy || isComputerTurn()) return@addPocketButton
                    choiceCands = emptyList()
                    pendingCands = emptyList()
                    selectedDrop = token
                    boardView.selected = null
                    boardView.targets = legal.filter { m ->
                        parseDrop(m)?.let { it.token == token } == true
                    }.mapNotNull { m -> parseDrop(m)?.square?.let { squareToRC(it) } }.toSet()
                    boardView.invalidate()
                }
            }
            return
        }

        // 4) 口袋里有子但当前没有可空降着法：塞拉万类只提示门控，不显示点了没反应的假按钮
        if (pocket.isNotEmpty()) {
            if (spec.id == "seirawan" || spec.id == "shouse") {
                // 口袋 FEN 同时包含双方门控子；只用己方剩余子生成提示，避免用完后仍显示假提示
                val ownReserve = VariantPieceStyles.gatingReserveLabels(pocket, whiteTurn)
                if (ownReserve.isNotEmpty()) {
                    addPocketButton("门控：首步可带${ownReserve.joinToString("/")}", null)
                }
            } else {
                val labels = LinkedHashSet<String>()
                for (ch in pocket) {
                    if (ch == '+') continue
                    val name = VariantPieceStyles.dropLabel(spec.id, ch.toString())
                    if (name.isNotBlank()) labels.add(name)
                }
                if (labels.isNotEmpty()) addPocketButton("口袋：${labels.joinToString("/")}", null)
            }
        }
    }

    private fun stateString(): String {
        val cfg = "${if (p1Computer) 1 else 0},${if (p2Computer) 1 else 0},${if (boardView.flipped) 1 else 0}"
        return history.joinToString(" ") + "|" + cfg
    }

    private fun restoreState(s: String): Boolean {
        return try {
            val p = s.split("|")
            if (p.size < 2) return false
            history.clear()
            if (p[0].isNotBlank()) history.addAll(p[0].trim().split(Regex("\\s+")).filter { it.isNotBlank() })
            val cfg = p[1].split(",")
            p1Computer = cfg.getOrElse(0) { "0" } == "1"
            p2Computer = cfg.getOrElse(1) { "1" } == "1"
            boardView.flipped = cfg.getOrElse(2) { "0" } == "1"
            true
        } catch (_: Exception) { false }
    }

    private fun persistState() = GameStore.put(this, storeKey, stateString())

    private fun setBusy(b: Boolean) {
        busy = b
        thinkingIndicator.visibility = if (b) View.VISIBLE else View.GONE
        btnUndo.isEnabled = history.isNotEmpty() && !busy
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        super.onDestroy()
        engine.shutdownSync()
        engine.destroyScope()
    }

    companion object {
        private const val EXTRA_VARIANT_ID = "variant_id"

        fun start(context: Context, variantId: String) {
            context.startActivity(
                Intent(context, VariantGameActivity::class.java).putExtra(EXTRA_VARIANT_ID, variantId)
            )
        }
    }
}