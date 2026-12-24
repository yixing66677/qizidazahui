package com.example.xiangqi.games.popular

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import com.example.xiangqi.i18n.I18nAlertDialog as AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.core.engine.RemoteEngineClient
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** 日本麻将（立直）：AI 优先走后端 Mortal v3（ONNX），不能连接时使用本地兜底。 */
class RiichiMahjongActivity : AppCompatActivity() {

    private var game = RiichiMahjongGame()
    private lateinit var tvAI1: TextView
    private lateinit var tvAI2: TextView
    private lateinit var tvAI3: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvNote: TextView
    private lateinit var tvInfo: TextView
    private lateinit var lastTileSmall: MahjongTileView
    private lateinit var handRow: FlowLayout
    private lateinit var btnChi: TextView
    private lateinit var btnPeng: TextView
    private lateinit var btnGang: TextView
    private lateinit var btnWin: TextView
    private lateinit var btnRiichi: TextView
    private lateinit var btnSkip: TextView
    private lateinit var btnDiscard: TextView
    private lateinit var btnHint: TextView
    private lateinit var btnRestart: TextView

    private var selectedIndex: Int? = null
    private var generation = 0
    private var aiRunning = false
    private var ended = false
    private var pendingDiscard: Pair<Int, Int>? = null
    private var pendingKakan: Pair<Int, Int>? = null
    private var engineNote = "本地兜底 AI"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = PopularUi.root(this)
        root.background = getDrawable(R.drawable.bg_table_felt)
        PopularUi.applyInsets(this, root)

        val table = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(PopularUi.dp(this@RiichiMahjongActivity, 6), PopularUi.dp(this@RiichiMahjongActivity, 3),
                PopularUi.dp(this@RiichiMahjongActivity, 6), PopularUi.dp(this@RiichiMahjongActivity, 3))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.40f)
            background = getDrawable(R.drawable.bg_wood_root)
        }
        tvAI1 = aiLabel(); tvAI2 = aiLabel(); tvAI3 = aiLabel()
        left.addView(tvAI1); left.addView(tvAI2); left.addView(tvAI3)
        tvStatus = PopularUi.label(this, "", 16f, Color.WHITE, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }
        lastTileSmall = MahjongTileView(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                PopularUi.dp(this@RiichiMahjongActivity, 28), PopularUi.dp(this@RiichiMahjongActivity, 37)
            ).apply { setMargins(0, PopularUi.dp(this@RiichiMahjongActivity, 1), PopularUi.dp(this@RiichiMahjongActivity, 5), PopularUi.dp(this@RiichiMahjongActivity, 1)) }
        }
        val statusBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        statusBox.addView(lastTileSmall); statusBox.addView(tvStatus)
        tvNote = PopularUi.label(this, "", 14f, Color.parseColor("#FFE082"), true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            gravity = Gravity.START
        }
        tvInfo = PopularUi.label(this, "", 12f, Color.parseColor("#FFE8D9B8")).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            gravity = Gravity.START
            maxLines = 7
            ellipsize = TextUtils.TruncateAt.END
        }
        left.addView(statusBox); left.addView(tvNote); left.addView(tvInfo)

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.60f)
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            setPadding(PopularUi.dp(this@RiichiMahjongActivity, 6), 0, PopularUi.dp(this@RiichiMahjongActivity, 6), 0)
        }
        handRow = FlowLayout(this).apply {
            verticalSpacing = PopularUi.dp(this@RiichiMahjongActivity, 8)
            centerRows = true
            setPadding(PopularUi.dp(this@RiichiMahjongActivity, 2), PopularUi.dp(this@RiichiMahjongActivity, 9),
                PopularUi.dp(this@RiichiMahjongActivity, 2), PopularUi.dp(this@RiichiMahjongActivity, 2))
        }
        scroll.addView(handRow, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        right.addView(scroll)

        val row1 = PopularUi.row(this)
        btnChi = PopularUi.button(this, "吃") { onChiClick() }
        btnPeng = PopularUi.button(this, "碰") { onPengClick() }
        btnGang = PopularUi.button(this, "杠") { onGangClick() }
        btnWin = PopularUi.button(this, "胡") { onWinClick() }
        row1.addView(btnChi); row1.addView(btnPeng); row1.addView(btnGang); row1.addView(btnWin)
        right.addView(row1)

        val row2 = PopularUi.row(this)
        btnRiichi = PopularUi.button(this, "立直", 13f) { onRiichiClick() }
        btnDiscard = PopularUi.button(this, "打出", 13f) { onDiscardClick() }
        btnSkip = PopularUi.button(this, "过", 13f) { onSkipClick() }
        btnHint = PopularUi.button(this, "提示", 13f) { onHintClick() }
        btnRestart = PopularUi.button(this, "重开", 13f) { newGame() }
        row2.addView(btnRiichi); row2.addView(btnDiscard); row2.addView(btnSkip); row2.addView(btnHint); row2.addView(btnRestart)
        right.addView(row2)
        table.addView(left); table.addView(right)
        root.addView(table)
        setContentView(root)
        val saved = GameStore.get(this, "mahjong_riichi")
        if (saved != null && restoreState(saved)) {
            generation++
            aiRunning = false
            selectedIndex = null
            ended = game.phase == RiichiMahjongGame.OVER
            engineNote = if (RemoteEngineClient.isEnabled(this)) "Mortal v3（后端）" else "本地兜底 AI"
            refreshAll()
            if (game.phase == RiichiMahjongGame.PLAYING &&
                !game.awaitingHumanClaim && !activeDiscard()) {
                val gen = generation
                lifecycleScope.launch { drive(gen) }
            }
        } else {
            newGame()
        }
    }

    private fun serializePair(p: Pair<Int, Int>?): String = p?.let { "${it.first},${it.second}" } ?: "-"

    private fun parsePair(text: String): Pair<Int, Int>? {
        if (text == "-") return null
        val parts = text.split(",")
        if (parts.size != 2) throw IllegalArgumentException()
        return (parts[0].toIntOrNull() ?: throw IllegalArgumentException()) to
            (parts[1].toIntOrNull() ?: throw IllegalArgumentException())
    }

    private fun persist() {
        if (!::tvStatus.isInitialized || aiRunning) return
        val text = serializePair(pendingDiscard) + "|" + serializePair(pendingKakan) + "|" + game.saveState()
        GameStore.put(this, "mahjong_riichi", text)
    }

    private fun restoreState(raw: String): Boolean {
        try {
            val parts = raw.split("|", limit = 3)
            if (parts.size < 3) return false
            pendingDiscard = parsePair(parts[0])
            pendingKakan = parsePair(parts[1])
            return game.loadState(parts[2])
        } catch (_: Exception) {
            return false
        }
    }

    override fun onPause() {
        if (!aiRunning) persist()
        super.onPause()
    }

    private fun aiLabel(): TextView = PopularUi.label(this, "", 11f, Color.parseColor("#FFF3E0")).apply {
        gravity = Gravity.START
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    private fun newGame() {
        generation++
        aiRunning = false
        ended = false
        pendingDiscard = null
        pendingKakan = null
        selectedIndex = null
        game = RiichiMahjongGame()
        engineNote = if (RemoteEngineClient.isEnabled(this)) "Mortal v3（后端）" else "本地兜底 AI"
        refreshAll()
        lifecycleScope.launch { drive(generation) }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun meldsText(seat: Int): String {
        val m = game.melds[seat]
        if (m.isEmpty()) return "—"
        return m.joinToString(" ") { meld -> meld.tiles().joinToString("") { MahjongTiles.name(it) } }
    }

    private fun riverText(seat: Int): String {
        val r = game.rivers[seat]
        if (r.isEmpty()) return "—"
        return r.takeLast(9).joinToString(" ") { MahjongTiles.name(it) } + if (r.size > 9) "…" else ""
    }

    private fun activeDiscard(): Boolean =
        game.phase == RiichiMahjongGame.PLAYING && game.current == 0 && !game.awaitingHumanClaim &&
            (game.humanJustDrew || game.pendingClaim)

    private fun humanTsumoScore(): RiichiScore? {
        if (!activeDiscard() || game.drawn[0] < 0) return null
        val sc = game.computeTsumo(0)
        return if (sc.valid) sc else null
    }

    private fun canRiichiAfterDiscard(hand: List<Int>, idx: Int): Boolean {
        if (idx !in hand.indices) return false
        if (game.riichiDeclared[0] || game.melds[0].any { it.isOpen }) return false
        if (game.scores[0] < 1000 || game.wall.size < 4) return false
        val h13 = ArrayList(hand).also { it.removeAt(idx) }
        return RiichiRules.isTenpai(h13, game.melds[0])
    }

    private fun humanCanRiichiNow(): Boolean {
        if (!activeDiscard() || game.riichiDeclared[0]) return false
        if (game.melds[0].any { it.isOpen }) return false
        if (game.scores[0] < 1000 || game.wall.size < 4) return false
        val seen = HashSet<Int>()
        for (t in game.hands[0]) {
            if (!seen.add(t)) continue
            val h13 = ArrayList(game.hands[0]).also { it.remove(t) }
            if (RiichiRules.isTenpai(h13, game.melds[0])) return true
        }
        return false
    }

    private fun onDiscardClick() {
        if (!activeDiscard()) { toast("现在不是你的出牌时机"); return }
        val idx = selectedIndex
        if (idx == null || idx !in game.hands[0].indices) { toast("请先点选一张要打出的牌"); return }
        val tile = game.hands[0][idx]
        if (game.riichiDeclared[0] && tile != game.drawn[0]) {
            toast("立直后只能摸切（打出刚摸到的牌）")
            return
        }
        game.discard(0, tile, tsumogiri = tile == game.drawn[0])
        game.pendingClaim = false
        selectedIndex = null
        pendingDiscard = 0 to tile
        refreshAll()
        val gen = generation
        lifecycleScope.launch { drive(gen) }
    }

    private fun onRiichiClick() {
        if (!activeDiscard() || game.riichiDeclared[0]) return
        val hand = game.hands[0]
        var chosen = -1
        val sel = selectedIndex
        if (sel != null && sel in hand.indices) {
            val t = hand[sel]
            val h13 = ArrayList(hand).also { it.removeAt(sel) }
            if (RiichiRules.isTenpai(h13, game.melds[0])) chosen = t
        }
        if (chosen < 0) {
            val seen = HashSet<Int>()
            // 优先摸切
            val order = ArrayList<Int>()
            if (game.drawn[0] in hand) order.add(game.drawn[0])
            order.addAll(hand)
            for (t in order) {
                if (!seen.add(t)) continue
                val h13 = ArrayList(hand).also { it.remove(t) }
                if (RiichiRules.isTenpai(h13, game.melds[0])) { chosen = t; break }
            }
        }
        if (chosen < 0) { toast("当前手牌未听牌，不能立直"); return }
        if (!game.declareRiichiAndDiscard(0, chosen)) {
            toast("立直条件不满足（需门清、听牌、1000 点以上、牌墙剩 4 张以上）")
            return
        }
        selectedIndex = null
        pendingDiscard = 0 to chosen
        refreshAll()
        val gen = generation
        lifecycleScope.launch { drive(gen) }
    }

    private fun onWinClick() {
        if (game.phase != RiichiMahjongGame.PLAYING) return
        if (game.awaitingHumanClaim && game.humanCanHu) {
            val pk = pendingKakan
            val loser = pk?.first ?: game.claimFrom
            val sc = game.declareWin(0, game.claimTile, false, loser, isChankan = pk != null)
            if (sc.valid) {
                game.awaitingHumanClaim = false
                pendingDiscard = null
                pendingKakan = null
                refreshAll()
                handleEnd()
            } else {
                toast(sc.error.ifEmpty { "不能荣和" })
            }
            return
        }
        if (activeDiscard()) {
            val sc = humanTsumoScore()
            if (sc != null) {
                game.declareWin(0, game.drawn[0], true)
                refreshAll(); handleEnd()
            } else {
                val raw = game.computeTsumo(0)
                toast(raw.error.ifEmpty { "没有役，不能自摸" })
            }
        }
    }

    private fun onPengClick() {
        if (!game.awaitingHumanClaim || !game.humanCanPeng) return
        val tile = game.claimTile
        val from = game.claimFrom
        // 见逃后改碰也视为放弃荣和：同巡振听（立直中则永久振听）
        if (game.humanCanHu) game.passWin(0)
        game.awaitingHumanClaim = false
        pendingDiscard = null
        game.current = 0
        game.doPon(0, tile, from)
        selectedIndex = null
        refreshAll()
    }

    private fun onGangClick() {
        if (game.phase != RiichiMahjongGame.PLAYING) return
        if (game.awaitingHumanClaim) {
            if (!game.humanCanGang) return
            val tile = game.claimTile
            val from = game.claimFrom
            if (game.humanCanHu) game.passWin(0)
            game.awaitingHumanClaim = false
            pendingDiscard = null
            game.current = 0
            game.doDaiminkan(0, tile, from)
            selectedIndex = null
            refreshAll()
            if (game.phase == RiichiMahjongGame.OVER) handleEnd()
            return
        }
        if (!activeDiscard()) return
        val options = ArrayList<Int>()
        game.findAnGang(0)?.let { options.add(it) }
        game.findKakan(0)?.let { if (it !in options) options.add(it) }
        if (options.isEmpty()) { toast("没有可以杠的牌"); return }
        if (options.size == 1) doHumanSelfGang(options[0])
        else {
            val labels = options.map { t ->
                if (game.findKakan(0) == t) "加杠 ${MahjongTiles.name(t)}" else "暗杠 ${MahjongTiles.name(t)}"
            }.toTypedArray()
            AlertDialog.Builder(this).setTitle("选择杠牌").setItems(labels) { _, which ->
                doHumanSelfGang(options[which])
            }.show()
        }
    }

    private fun doHumanSelfGang(tile: Int) {
        val isAn = game.hands[0].count { it == tile } >= 4
        if (isAn) {
            game.doAnGang(0, tile)
        } else {
            val ronSeat = firstRonSeat(0, tile, includeHuman = false, isChankan = true)
            if (ronSeat > 0) {
                game.declareWin(ronSeat, tile, false, 0, isChankan = true)
                selectedIndex = null
                refreshAll()
                handleEnd()
                return
            }
            game.doKakan(0, tile)
        }
        selectedIndex = null
        refreshAll()
        if (game.phase == RiichiMahjongGame.OVER) handleEnd()
    }

    private fun onChiClick() {
        if (!game.awaitingHumanClaim || game.humanChiOptions.isEmpty()) return
        val options = game.humanChiOptions
        val tile = game.claimTile
        val from = game.claimFrom
        fun choose(opt: List<Int>) {
            if (game.humanCanHu) game.passWin(0)
            game.awaitingHumanClaim = false
            pendingDiscard = null
            game.current = 0
            game.doChi(0, opt, tile, from)
            selectedIndex = null
            refreshAll()
        }
        if (options.size == 1) choose(options[0])
        else {
            val labels = options.map { it.joinToString(" ") { t -> MahjongTiles.name(t) } }.toTypedArray()
            AlertDialog.Builder(this).setTitle("选择吃牌组合").setItems(labels) { _, which ->
                choose(options[which])
            }.show()
        }
    }

    private fun onHintClick() {
        if (game.phase != RiichiMahjongGame.PLAYING) { toast("本局已结束，点「重开」再来一局"); return }
        if (game.awaitingHumanClaim) {
            val isChankan = pendingKakan != null
            val canRon = game.humanCanHu && game.computeRon(0, game.claimTile, isChankan).valid
            val rec = when {
                canRon -> if (isChankan) "胡（抢杠）" else "胡（接炮）"
                game.humanCanGang -> "杠"
                game.humanCanPeng -> "碰"
                game.humanChiOptions.isNotEmpty() -> "吃"
                else -> "过"
            }
            val msg = "提示：建议选「$rec」"
            tvStatus.text = msg
            toast(msg)
            return
        }
        if (!activeDiscard()) { toast("现在不是你的出牌时机，请稍候"); return }
        if (humanTsumoScore() != null) {
            val msg = "提示：可以按「胡」自摸，不要拆牌"
            tvStatus.text = msg
            toast(msg)
            return
        }
        val hand = game.hands[0]
        if (hand.isEmpty()) { toast("当前没有可打出的牌"); return }
        val tile: Int
        val idx: Int
        if (game.riichiDeclared[0]) {
            tile = if (game.drawn[0] >= 0) game.drawn[0] else hand.last()
            idx = hand.indexOfLast { it == tile }.let { if (it >= 0) it else hand.size - 1 }
        } else {
            tile = MahjongTiles.chooseLocalDiscard(hand, game.melds[0].size, visibleCounts(), allowQuadAsTwoPairs = false)
            idx = hand.indexOf(tile).let { if (it >= 0) it else 0 }
        }
        selectedIndex = idx
        refreshAll()
        val suffix = when {
            game.riichiDeclared[0] -> "（已立直，摸切）"
            canRiichiAfterDiscard(hand, idx) -> "；打这张后即听牌，也可直接按「立直」"
            humanCanRiichiNow() -> "；另有可立直的出牌（按「立直」会自动切出听牌张）"
            else -> ""
        }
        val msg = "提示：建议打出「${MahjongTiles.name(hand[idx])}」（已帮你选中）$suffix"
        tvStatus.text = msg
        toast(msg)
    }

    private fun onSkipClick() {
        if (!game.awaitingHumanClaim) return
        if (game.humanCanHu) game.passWin(0)
        val from = game.claimFrom
        val tile = game.claimTile
        val pk = pendingKakan
        pendingKakan = null
        game.awaitingHumanClaim = false
        game.humanChiOptions = emptyList()
        selectedIndex = null
        if (pk != null) {
            // 放弃抢杠后仍需让其他电脑判定抢杠，否则继续执行加杠并补牌
            val aiRon = firstRonSeat(pk.first, pk.second, includeHuman = false, isChankan = true)
            if (aiRon > 0) {
                game.declareWin(aiRon, pk.second, false, pk.first, isChankan = true)
                refreshAll()
                handleEnd()
                return
            }
            game.current = pk.first
            game.doKakan(pk.first, pk.second)
            refreshAll()
            val gen = generation
            lifecycleScope.launch { drive(gen) }
            return
        }
        pendingDiscard = from to tile
        refreshAll()
        val gen = generation
        lifecycleScope.launch { drive(gen) }
    }

    private fun promptHumanClaim(tile: Int, from: Int, hu: Boolean, peng: Boolean, gang: Boolean, chi: List<List<Int>>) {
        game.awaitingHumanClaim = true
        game.claimTile = tile
        game.claimFrom = from
        game.humanCanHu = hu
        game.humanCanPeng = peng
        game.humanCanGang = gang
        game.humanChiOptions = chi
        refreshAll()
    }

    private fun firstRonSeat(discarder: Int, tile: Int, includeHuman: Boolean, isChankan: Boolean = false): Int {
        if (game.phase != RiichiMahjongGame.PLAYING) return -1
        for (step in 1..3) {
            val seat = (discarder + step) % 4
            if (seat == discarder) continue
            if (seat == 0 && !includeHuman) continue
            if (game.computeRon(seat, tile, isChankan).valid) return seat
        }
        return -1
    }

    /** 加杠前判定抢杠：电脑能抢则直接和，人类能抢则弹窗。返回 true 表示已打断加杠流程。 */
    private fun beginChankanCheck(kongSeat: Int, tile: Int): Boolean {
        val ron = firstRonSeat(kongSeat, tile, includeHuman = true, isChankan = true)
        if (ron == 0) {
            pendingKakan = kongSeat to tile
            pendingDiscard = null
            promptHumanClaim(tile, kongSeat, hu = true, peng = false, gang = false, chi = emptyList())
            return true
        }
        if (ron > 0) {
            game.declareWin(ron, tile, false, kongSeat, isChankan = true)
            refreshAll()
            return true
        }
        return false
    }

    private suspend fun tryAiRon(discarder: Int, tile: Int, gen: Int): Boolean {
        if (gen != generation) return false
        if (game.phase != RiichiMahjongGame.PLAYING) return false
        val seat = firstRonSeat(discarder, tile, includeHuman = false)
        if (seat >= 0) {
            game.declareWin(seat, tile, false, discarder)
            refreshAll()
            return true
        }
        return false
    }

    private data class RiichiAiClaim(
        val seat: Int,
        val type: String,
        val canPon: Boolean,
        val canKan: Boolean,
        val chiOption: List<Int>?
    )

    private fun visibleCounts(): IntArray {
        val v = IntArray(34)
        for (s in 0..3) {
            for (t in game.rivers[s]) if (t in 0..33) v[t]++
            for (m in game.melds[s]) for (t in m.tiles()) if (t in 0..33) v[t]++
        }
        return v
    }

    private fun handWithout(hand: List<Int>, tile: Int, count: Int): List<Int> {
        val out = ArrayList(hand)
        repeat(count) {
            val idx = out.indexOf(tile)
            if (idx >= 0) out.removeAt(idx)
        }
        return out
    }

    private suspend fun tryAiClaim(discarder: Int, tile: Int, gen: Int): Boolean {
        if (gen != generation) return false
        if (game.phase != RiichiMahjongGame.PLAYING) return false
        val useBackend = RemoteEngineClient.isEnabled(this)
        val claims = ArrayList<RiichiAiClaim>()
        for (step in 1..3) {
            val seat = (discarder + step) % 4
            if (seat == 0 || seat == discarder) continue
            val canPon = game.canPon(seat, tile)
            val canKan = game.canDaiminkan(seat, tile)
            val chis = game.canChi(seat, tile)
            if (!canPon && !canKan && chis.isEmpty()) continue
            if (useBackend) {
                val reply = askMortal(seat)
                if (gen != generation) return false
                if (reply == null) continue
                val type = reply.optString("type", "")
                when (type) {
                    "hora" -> claims.add(RiichiAiClaim(seat, "hora", false, false, null))
                    "pon" -> if (canPon) claims.add(RiichiAiClaim(seat, "pon", true, false, null))
                    "daiminkan" -> if (canKan) claims.add(RiichiAiClaim(seat, "daiminkan", false, true, null))
                    "chi" -> if (chis.isNotEmpty()) {
                        val consumed = reply.optJSONArray("consumed")
                        val opt = ArrayList<Int>().also { it.add(tile) }
                        if (consumed != null) for (i in 0 until consumed.length()) {
                            val t = game.tileFromMjai(consumed.optString(i, ""))
                            if (t >= 0) opt.add(t)
                        }
                        val sorted = opt.sorted()
                        if (sorted.size == 3 && chis.any { it.toSet() == sorted.toSet() }) {
                            claims.add(RiichiAiClaim(seat, "chi", false, false, sorted))
                        }
                    }
                }
            } else {
                // 本地兜底：用向听数判断是否值得鸣牌；立直后不能鸣牌
                if (game.riichiDeclared[seat]) continue
                val hand = game.hands[seat]
                val mc = game.melds[seat].size
                val before = MahjongShanten.shanten(hand, mc, allowQuadAsTwoPairs = false)
                if (canKan && game.wall.isNotEmpty()) {
                    val afterHand = handWithout(hand, tile, 3)
                    val after = MahjongShanten.shanten(afterHand, mc + 1, allowQuadAsTwoPairs = false)
                    if (after <= before) claims.add(RiichiAiClaim(seat, "daiminkan", false, true, null))
                }
                if (canPon) {
                    val afterHand = handWithout(hand, tile, 2)
                    // 碰后还要打一张：用“碰完再打一张”的真实向听数判断，避免误判为白赚一向听。
                    val after = MahjongShanten.bestShantenAfterDiscard(afterHand, mc + 1, allowQuadAsTwoPairs = false)
                    if (after < before || (MahjongTiles.isTerminalOrHonor(tile) && after <= before)) {
                        claims.add(RiichiAiClaim(seat, "pon", true, false, null))
                    }
                }
                if (chis.isNotEmpty()) {
                    var bestOpt: List<Int>? = null
                    var bestAfter = 99
                    for (opt in chis) {
                        val rem = ArrayList(hand)
                        var ok = true
                        for (t in opt) {
                            if (t == tile) continue
                            if (!rem.remove(t)) { ok = false; break }
                        }
                        if (!ok) continue
                        val after = MahjongShanten.bestShantenAfterDiscard(rem, mc + 1, allowQuadAsTwoPairs = false)
                        if (after < before && after < bestAfter) {
                            bestAfter = after
                            bestOpt = opt
                        }
                    }
                    if (bestOpt != null) claims.add(RiichiAiClaim(seat, "chi", false, false, bestOpt))
                }
            }
        }
        // 荣和 > 碰/杠 > 吃；同级按逆时针最近座位
        val chosen = claims.firstOrNull { it.type == "hora" && game.computeRon(it.seat, tile).valid }
            ?: claims.firstOrNull { (it.type == "pon" && it.canPon) || (it.type == "daiminkan" && it.canKan) }
            ?: claims.firstOrNull { it.type == "chi" && it.chiOption != null }
            ?: return false
        when (chosen.type) {
            "hora" -> {
                game.declareWin(chosen.seat, tile, false, discarder)
                refreshAll()
                return true
            }
            "pon" -> {
                game.doPon(chosen.seat, tile, discarder)
                game.current = chosen.seat
                refreshAll()
                return true
            }
            "daiminkan" -> {
                game.doDaiminkan(chosen.seat, tile, discarder)
                game.current = chosen.seat
                refreshAll()
                return true
            }
            "chi" -> {
                val sorted = chosen.chiOption ?: return false
                game.doChi(chosen.seat, sorted, tile, discarder)
                game.current = chosen.seat
                refreshAll()
                return true
            }
        }
        return false
    }

    private suspend fun askMortal(seat: Int): JSONObject? {
        val body = game.riichiRequest(seat)
        val json = RemoteEngineClient.mahjongRiichi(this, body) ?: return null
        val eng = json.optString("engine", "")
        if (eng.isNotEmpty()) engineNote = eng
        return json.optJSONObject("reply") ?: json
    }

    private suspend fun chooseAiAction(seat: Int, gen: Int): JSONObject? {
        if (!RemoteEngineClient.isEnabled(this)) return null
        return askMortal(seat)
    }

    private fun localFallbackDiscard(seat: Int): Int {
        val hand = game.hands[seat]
        if (game.riichiDeclared[seat]) {
            val d = game.drawn[seat]
            if (d in hand) return d
            return hand.lastOrNull() ?: 0
        }
        return MahjongTiles.chooseLocalDiscard(hand, game.melds[seat].size, visibleCounts(), allowQuadAsTwoPairs = false)
    }

    private suspend fun drive(gen: Int) {
        if (aiRunning) return
        aiRunning = true
        try {
            while (gen == generation && game.phase == RiichiMahjongGame.PLAYING) {
                if (game.awaitingHumanClaim) break
                val pd = pendingDiscard
                if (pd != null) {
                    pendingDiscard = null
                    val (discarder, tile) = pd
                    // 人类已经按过「过」，这里只处理电脑的荣和/吃碰杠
                    if (resolveDiscardForOthers(discarder, tile, gen, allowHumanClaim = false)) {
                        if (game.phase == RiichiMahjongGame.OVER) break
                        refreshAll()
                        continue
                    }
                    game.current = (discarder + 1) % 4
                    game.afterKong = false
                    refreshAll()
                    continue
                }
                val seat = game.current
                if (seat == 0) {
                    if (!game.humanJustDrew && !game.pendingClaim && game.drawn[0] < 0) {
                        game.draw(0)
                        if (game.phase == RiichiMahjongGame.OVER) { refreshAll(); break }
                        refreshAll()
                    }
                    break
                }
                // 电脑回合：吃碰后不摸牌
                if (!game.pendingClaim && game.drawn[seat] < 0) {
                    game.draw(seat)
                    if (game.phase == RiichiMahjongGame.OVER) { refreshAll(); break }
                }
                var discarded = false
                while (game.phase == RiichiMahjongGame.PLAYING && !discarded) {
                    val d = game.drawn[seat]
                    if (d >= 0) {
                        val sc = game.computeTsumo(seat)
                        if (sc.valid) {
                            game.declareWin(seat, d, true)
                            refreshAll()
                            break
                        }
                    }
                    val reply = if (RemoteEngineClient.isEnabled(this)) askMortal(seat) else null
                    if (gen != generation) break
                    if (reply != null) {
                        val type = reply.optString("type", "")
                        when (type) {
                            "reach" -> {
                                val dTile = game.drawn[seat]
                                if (dTile >= 0 && game.declareRiichiAndDiscard(seat, dTile)) {
                                    game.pendingClaim = false
                                    discarded = true
                                } else {
                                    val ft = localFallbackDiscard(seat)
                                    game.discard(seat, ft, tsumogiri = ft == game.drawn[seat])
                                    game.pendingClaim = false
                                    discarded = true
                                }
                            }
                            "ankan", "kakan" -> {
                                val tilesArr = reply.optJSONArray("consumed")
                                val t0 = game.tileFromMjai(reply.optString("pai", ""))
                                val tile = if (t0 >= 0) t0 else if (tilesArr != null && tilesArr.length() > 0)
                                    game.tileFromMjai(tilesArr.optString(0, "")) else -1
                                if (type == "ankan" && tile >= 0 && game.canAnGang(seat, tile)) {
                                    game.doAnGang(seat, tile)
                                    refreshAll()
                                    continue
                                } else if (type == "kakan" && tile >= 0 && game.findKakan(seat) == tile) {
                                    if (beginChankanCheck(seat, tile)) {
                                        refreshAll()
                                        break
                                    }
                                    game.doKakan(seat, tile)
                                    refreshAll()
                                    continue
                                } else {
                                    val ft = localFallbackDiscard(seat)
                                    game.discard(seat, ft, tsumogiri = ft == game.drawn[seat])
                                    game.pendingClaim = false
                                    discarded = true
                                }
                            }
                            "dahai" -> {
                                val requested = game.tileFromMjai(reply.optString("pai", ""))
                                // 立直后只能摸切，后端若返回其它牌则强制改打刚摸到的牌
                                val tile = if (game.riichiDeclared[seat]) game.drawn[seat] else requested
                                if (tile in game.hands[seat]) {
                                    val tsumo = game.riichiDeclared[seat] || reply.optBoolean("tsumogiri", tile == game.drawn[seat])
                                    game.discard(seat, tile, tsumogiri = tsumo)
                                } else {
                                    val ft = localFallbackDiscard(seat)
                                    game.discard(seat, ft, tsumogiri = ft == game.drawn[seat])
                                }
                                game.pendingClaim = false
                                discarded = true
                            }
                            else -> {
                                val ft = localFallbackDiscard(seat)
                                game.discard(seat, ft, tsumogiri = ft == game.drawn[seat])
                                game.pendingClaim = false
                                discarded = true
                            }
                        }
                    } else {
                        // 本地兜底：能杠就杠；门清听牌就立直摸切；否则本地启发出牌
                        val ag = game.findAnGang(seat)
                        if (ag != null) { game.doAnGang(seat, ag); refreshAll(); continue }
                        val kg = game.findKakan(seat)
                        if (kg != null) {
                            if (beginChankanCheck(seat, kg)) {
                                refreshAll()
                                break
                            }
                            game.doKakan(seat, kg)
                            refreshAll()
                            continue
                        }
                        if (d >= 0 && !game.riichiDeclared[seat] && game.melds[seat].all { !it.isOpen } &&
                            game.scores[seat] >= 1000 && game.wall.size >= 4) {
                            val h13 = ArrayList(game.hands[seat]).also { it.remove(d) }
                            if (RiichiRules.isTenpai(h13, game.melds[seat])) {
                                game.declareRiichiAndDiscard(seat, d)
                                game.pendingClaim = false
                                discarded = true
                                break
                            }
                        }
                        val tile = localFallbackDiscard(seat)
                        game.discard(seat, tile, tsumogiri = tile == game.drawn[seat])
                        game.pendingClaim = false
                        discarded = true
                    }
                }
                if (game.phase == RiichiMahjongGame.OVER) { refreshAll(); break }
                if (!discarded) continue
                val tile = game.lastDiscard
                val actor = game.lastDiscarder
                if (tile < 0 || actor != seat) continue
                refreshAll()
                // 人类与电脑统一按逆时针最近座位判定荣和，距离出牌者更近者优先
                val ronSeat = firstRonSeat(seat, tile, includeHuman = true)
                if (ronSeat == 0) {
                    promptHumanClaim(tile, seat, true, false, false, emptyList())
                    break
                }
                if (ronSeat > 0) {
                    game.declareWin(ronSeat, tile, false, seat)
                    refreshAll()
                    break
                }
                val peng = game.canPon(0, tile)
                val gang = game.canDaiminkan(0, tile)
                val chi = game.canChi(0, tile)
                if (peng || gang || chi.isNotEmpty()) {
                    promptHumanClaim(tile, seat, false, peng, gang, chi)
                    break
                }
                if (resolveDiscardForOthers(seat, tile, gen, allowHumanClaim = false)) {
                    if (gen != generation) break
                    if (game.phase == RiichiMahjongGame.OVER) break
                    refreshAll()
                    continue
                }
                if (gen != generation) break
                game.current = (seat + 1) % 4
                game.afterKong = false
                refreshAll()
            }
        } finally {
            if (gen == generation) aiRunning = false
        }
        if (gen == generation) {
            refreshAll()
            if (game.phase == RiichiMahjongGame.OVER) handleEnd()
        }
    }

    /** 处理一张弃牌被电脑荣和/吃碰杠。返回 true 表示已结束/被鸣牌（current 已设）。 */
    private suspend fun resolveDiscardForOthers(discarder: Int, tile: Int, gen: Int, allowHumanClaim: Boolean): Boolean {
        if (gen != generation) return false
        if (game.phase != RiichiMahjongGame.PLAYING) return true
        if (allowHumanClaim && discarder != 0) {
            val ronSeat = firstRonSeat(discarder, tile, includeHuman = true)
            if (ronSeat == 0) {
                promptHumanClaim(tile, discarder, true, false, false, emptyList())
                return true
            }
            if (ronSeat > 0) {
                game.declareWin(ronSeat, tile, false, discarder)
                refreshAll()
                return true
            }
            val peng = game.canPon(0, tile)
            val gang = game.canDaiminkan(0, tile)
            val chi = game.canChi(0, tile)
            if (peng || gang || chi.isNotEmpty()) {
                promptHumanClaim(tile, discarder, false, peng, gang, chi)
                return true
            }
        }
        if (tryAiRon(discarder, tile, gen)) return true
        if (gen != generation) return false
        if (tryAiClaim(discarder, tile, gen)) return true
        return false
    }

    private suspend fun afterHumanDiscard(tile: Int, gen: Int): Boolean {
        if (gen != generation) return true
        if (game.phase != RiichiMahjongGame.PLAYING) return true
        return resolveDiscardForOthers(0, tile, gen, allowHumanClaim = false)
    }

    private fun handleEnd() {
        if (ended) return
        ended = true
        val text = game.roundOverText.ifEmpty { if (game.winner < 0) "流局" else "对局结束" }
        tvStatus.text = text
        toast(text.lineSequence().firstOrNull() ?: text)
    }

    private fun refreshAll() {
        tvAI1.text = "南家 · 手牌${game.hands[1].size} · 副露 ${meldsText(1)}\n弃牌 ${riverText(1)}"
        tvAI2.text = "西家 · 手牌${game.hands[2].size} · 副露 ${meldsText(2)}\n弃牌 ${riverText(2)}"
        tvAI3.text = "北家 · 手牌${game.hands[3].size} · 副露 ${meldsText(3)}\n弃牌 ${riverText(3)}"

        val doraTxt = game.doraIndicators.joinToString(",") { MahjongTiles.name(it) }
        if (game.lastDiscard in 0..33) {
            lastTileSmall.visibility = View.VISIBLE
            lastTileSmall.setTile(game.lastDiscard, false)
        } else {
            lastTileSmall.visibility = View.GONE
        }
        tvStatus.text = when {
            game.phase == RiichiMahjongGame.OVER && game.winner < 0 -> game.roundOverText.ifEmpty { "流局" }
            game.phase == RiichiMahjongGame.OVER -> "对局结束（${game.seatName(game.winner)}）"
            game.awaitingHumanClaim -> "可以响应 ${MahjongTiles.name(game.claimTile)}：胡/杠/碰/吃/过"
            activeDiscard() -> "轮到你出牌：点选牌后按「打出」"
            else -> "${game.seatName(game.current)} 思考中… · 牌墙 ${game.wall.size}"
        }
        tvNote.text = game.lastActionNote
        tvInfo.text = buildString {
            append("立直麻将（东风战一局 · 宝牌指示 ${doraTxt}）\n")
            append("AI：$engineNote\n")
            append("点数：你 ${game.scores[0]} / ${game.scores[1]} / ${game.scores[2]} / ${game.scores[3]} · 立直棒 ${game.kyotaku}\n")
            append("牌墙 ${game.wall.size} · 你的副露：${meldsText(0)}\n")
            append("你的弃牌：${riverText(0)}")
            if (game.isFuriten(0) && game.phase == RiichiMahjongGame.PLAYING) append(" · 振听中（不能荣和）")
            if (game.riichiDeclared[0]) append(" · 已立直")
            if (game.phase == RiichiMahjongGame.OVER && game.winner >= 0 && game.winScore != null) {
                append("\n${game.winScore!!.han}番 ${game.winScore!!.fu}符：")
                append(game.winScore!!.yaku.joinToString("、") { "${it.name}${it.han}番" })
            }
        }

        val active = activeDiscard()
        if (!active) selectedIndex = null
        refreshHand(active)

        val selfGang = active && (game.findAnGang(0) != null || game.findKakan(0) != null)
        btnDiscard.isEnabled = active && selectedIndex != null
        btnChi.isEnabled = game.phase == RiichiMahjongGame.PLAYING && game.awaitingHumanClaim && game.humanChiOptions.isNotEmpty()
        btnPeng.isEnabled = game.phase == RiichiMahjongGame.PLAYING && game.awaitingHumanClaim && game.humanCanPeng
        btnGang.isEnabled = (game.phase == RiichiMahjongGame.PLAYING && game.awaitingHumanClaim && game.humanCanGang) || selfGang
        btnWin.isEnabled = game.phase == RiichiMahjongGame.PLAYING &&
            ((game.awaitingHumanClaim && game.humanCanHu) || (active && humanTsumoScore() != null))
        btnRiichi.isEnabled = game.phase == RiichiMahjongGame.PLAYING && humanCanRiichiNow()
        btnSkip.isEnabled = game.phase == RiichiMahjongGame.PLAYING && game.awaitingHumanClaim
        for (b in listOf(btnChi, btnPeng, btnGang, btnWin, btnRiichi, btnSkip, btnDiscard, btnRestart)) {
            b.alpha = if (b.isEnabled) 1f else 0.4f
        }
        persist()
    }

    private fun refreshHand(active: Boolean) {
        handRow.removeAllViews()
        val hand = game.hands[0]
        if (selectedIndex != null && selectedIndex !in hand.indices) selectedIndex = null
        val land = PopularUi.isLandscape(this)
        val tw = if (land) 40 else 46
        val th = if (land) 53 else 61
        val lift = PopularUi.dp(this@RiichiMahjongActivity, if (land) 7 else 8).toFloat()
        for (i in hand.indices) {
            val tile = hand[i]
            val sel = selectedIndex == i
            val view = MahjongTileView(this).apply {
                setTile(tile, sel)
                layoutParams = LinearLayout.LayoutParams(
                    PopularUi.dp(this@RiichiMahjongActivity, tw), PopularUi.dp(this@RiichiMahjongActivity, th)
                ).apply { setMargins(PopularUi.dp(this@RiichiMahjongActivity, 1), 0, PopularUi.dp(this@RiichiMahjongActivity, 1), 0) }
                translationY = if (sel) -lift else 0f
                alpha = if (active) 1f else 0.9f
                isClickable = active
                setOnClickListener {
                    if (activeDiscard()) {
                        selectedIndex = if (selectedIndex == i) null else i
                        refreshAll()
                    }
                }
            }
            handRow.addView(view)
        }
    }
}