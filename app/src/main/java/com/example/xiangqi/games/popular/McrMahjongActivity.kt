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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** 国际麻将（国标 MCR，无花牌，8 番起和）：AI 优先走后端 IJCAI-2026 冠军 kdens3，断线时用本地兜底。 */
class McrMahjongActivity : AppCompatActivity() {

    private var game = McrMahjongGame()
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
    private var aiBusy = false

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
            setPadding(PopularUi.dp(this@McrMahjongActivity, 6), PopularUi.dp(this@McrMahjongActivity, 3),
                PopularUi.dp(this@McrMahjongActivity, 6), PopularUi.dp(this@McrMahjongActivity, 3))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.42f)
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
                PopularUi.dp(this@McrMahjongActivity, 28), PopularUi.dp(this@McrMahjongActivity, 37)
            ).apply { setMargins(0, PopularUi.dp(this@McrMahjongActivity, 1), PopularUi.dp(this@McrMahjongActivity, 5), PopularUi.dp(this@McrMahjongActivity, 1)) }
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
            maxLines = 6
            ellipsize = TextUtils.TruncateAt.END
        }
        left.addView(statusBox); left.addView(tvNote); left.addView(tvInfo)

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.58f)
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            setPadding(PopularUi.dp(this@McrMahjongActivity, 6), 0, PopularUi.dp(this@McrMahjongActivity, 6), 0)
        }
        handRow = FlowLayout(this).apply {
            verticalSpacing = PopularUi.dp(this@McrMahjongActivity, 8)
            centerRows = true
            setPadding(PopularUi.dp(this@McrMahjongActivity, 2), PopularUi.dp(this@McrMahjongActivity, 9),
                PopularUi.dp(this@McrMahjongActivity, 2), PopularUi.dp(this@McrMahjongActivity, 2))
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
        btnDiscard = PopularUi.button(this, "打出") { onDiscardClick() }
        btnSkip = PopularUi.button(this, "过") { onSkipClick() }
        btnHint = PopularUi.button(this, "提示") { onHintClick() }
        btnRestart = PopularUi.button(this, "重开") { newGame() }
        row2.addView(btnDiscard); row2.addView(btnSkip); row2.addView(btnHint); row2.addView(btnRestart)
        right.addView(row2)
        table.addView(left); table.addView(right)
        root.addView(table)
        setContentView(root)
        val saved = GameStore.get(this, "mahjong_mcr")
        if (saved != null && restoreState(saved)) {
            generation++
            aiRunning = false
            aiBusy = false
            selectedIndex = null
            ended = game.phase == McrMahjongGame.OVER
            engineNote = if (RemoteEngineClient.isEnabled(this)) "MCR kdens3（后端）" else "本地兜底 AI"
            refreshAll()
            if (game.phase == McrMahjongGame.PLAYING &&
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
        if (!::tvStatus.isInitialized || aiRunning || aiBusy) return
        val text = serializePair(pendingDiscard) + "|" + serializePair(pendingKakan) + "|" + game.saveState()
        GameStore.put(this, "mahjong_mcr", text)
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
        if (!aiRunning && !aiBusy) persist()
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
        aiBusy = false
        game = McrMahjongGame()
        engineNote = if (RemoteEngineClient.isEnabled(this)) "MCR kdens3（后端）" else "本地兜底 AI"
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
        game.phase == McrMahjongGame.PLAYING && game.current == 0 && !game.awaitingHumanClaim &&
            (game.humanJustDrew || game.pendingClaim)

    private fun humanSelfWin(): McrFanResult? {
        if (!activeDiscard()) return null
        val drawn = game.drawn[0]
        if (drawn < 0) return null
        val r = game.computeWin(0, drawn, true, game.afterKong, game.lastDrawWasWallLast)
        return if (r.total >= 8) r else null
    }

    private fun onDiscardClick() {
        if (!activeDiscard()) { toast("现在不是你的出牌时机"); return }
        val idx = selectedIndex
        if (idx == null || idx !in game.hands[0].indices) { toast("请先点选一张要打出的牌"); return }
        val tile = game.hands[0][idx]
        game.discard(0, tile)
        game.pendingClaim = false
        selectedIndex = null
        pendingDiscard = 0 to tile
        refreshAll()
        val gen = generation
        lifecycleScope.launch { drive(gen) }
    }

    private fun onWinClick() {
        if (game.phase != McrMahjongGame.PLAYING) return
        if (game.awaitingHumanClaim && game.humanCanHu) {
            val robKong = pendingKakan != null
            val res = game.computeWin(0, game.claimTile, false, robKong, game.wall.isEmpty())
            if (res.total < 8) { toast("国标麻将需要 8 番起和，当前只有 ${res.total} 番"); return }
            game.awaitingHumanClaim = false
            pendingDiscard = null
            pendingKakan = null
            game.declareWin(0, game.claimTile, false, robKong, game.wall.isEmpty(), loserSeat = game.claimFrom)
            refreshAll()
            handleEnd()
            return
        }
        if (activeDiscard() && game.drawn[0] >= 0) {
            val r = humanSelfWin()
            if (r != null) {
                game.declareWin(0, game.drawn[0], true, game.afterKong, game.lastDrawWasWallLast)
                refreshAll(); handleEnd()
            } else {
                toast("当前手牌不足 8 番，不能胡")
            }
        }
    }

    private fun onPengClick() {
        if (!game.awaitingHumanClaim || !game.humanCanPeng) return
        val tile = game.claimTile
        val from = game.claimFrom
        game.awaitingHumanClaim = false
        pendingDiscard = null
        game.current = 0
        game.doPeng(0, tile, from)
        selectedIndex = null
        refreshAll()
    }

    private fun onGangClick() {
        if (game.phase != McrMahjongGame.PLAYING) return
        if (game.awaitingHumanClaim) {
            if (!game.humanCanGang) return
            val tile = game.claimTile
            val from = game.claimFrom
            game.awaitingHumanClaim = false
            pendingDiscard = null
            game.current = 0
            game.doGang(0, tile, from)
            selectedIndex = null
            refreshAll()
            if (game.phase == McrMahjongGame.OVER) handleEnd()
            return
        }
        if (!activeDiscard() || game.drawn[0] < 0) return
        val options = ArrayList<Int>()
        game.findAnGang(0)?.let { options.add(it) }
        game.findBuGang(0)?.let { if (it !in options) options.add(it) }
        if (options.isEmpty()) { toast("没有可以杠的牌"); return }
        if (options.size == 1) {
            doHumanSelfGang(options[0])
        } else {
            val labels = options.map { t ->
                if (game.findBuGang(0) == t && game.hands[0].count { it == t } < 4) "加杠 ${MahjongTiles.name(t)}" else "暗杠 ${MahjongTiles.name(t)}"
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
            // 国标：加杠时其他玩家可以抢杠和（按 8 番起和）
            val robber = firstRonSeat(0, tile, includeHuman = false, aboutKong = true)
            if (robber >= 0) {
                game.declareWin(robber, tile, false, true, game.wall.isEmpty(), loserSeat = 0)
                selectedIndex = null
                refreshAll()
                handleEnd()
                return
            }
            game.doBuGang(0, tile)
        }
        selectedIndex = null
        refreshAll()
        if (game.phase == McrMahjongGame.OVER) handleEnd()
    }

    private fun onChiClick() {
        if (!game.awaitingHumanClaim || game.humanChiOptions.isEmpty()) return
        val options = game.humanChiOptions
        val tile = game.claimTile
        val from = game.claimFrom
        fun choose(opt: List<Int>) {
            game.awaitingHumanClaim = false
            pendingDiscard = null
            game.current = 0
            game.doChi(0, opt, tile, from)
            selectedIndex = null
            refreshAll()
        }
        if (options.size == 1) {
            choose(options[0])
        } else {
            val labels = options.map { it.joinToString(" ") { t -> MahjongTiles.name(t) } }.toTypedArray()
            AlertDialog.Builder(this).setTitle("选择吃牌组合").setItems(labels) { _, which ->
                choose(options[which])
            }.show()
        }
    }

    private fun onHintClick() {
        if (game.phase != McrMahjongGame.PLAYING) { toast("本局已结束，点「重开」再来一局"); return }
        if (game.awaitingHumanClaim) {
            val canRon = game.humanCanHu &&
                game.computeWin(0, game.claimTile, false, pendingKakan != null, game.wall.isEmpty()).total >= 8
            val rec = when {
                canRon -> "胡（接炮）"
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
        if (humanSelfWin() != null) {
            val msg = "提示：可以按「胡」自摸，不要拆牌"
            tvStatus.text = msg
            toast(msg)
            return
        }
        val hand = game.hands[0]
        if (hand.isEmpty()) { toast("当前没有可打出的牌"); return }
        val tile = MahjongTiles.chooseLocalDiscard(hand, game.melds[0].size, visibleCounts())
        var idx = hand.indexOf(tile)
        if (idx < 0) idx = 0
        selectedIndex = idx
        refreshAll()
        val canSelfGang = game.findAnGang(0) != null || game.findBuGang(0) != null
        val suffix = if (canSelfGang) "；当前也可考虑按「杠」" else ""
        val msg = "提示：建议打出「${MahjongTiles.name(hand[idx])}」（已帮你选中）$suffix"
        tvStatus.text = msg
        toast(msg)
    }

    private fun onSkipClick() {
        if (!game.awaitingHumanClaim) return
        val pk = pendingKakan
        if (pk != null) {
            pendingKakan = null
            game.awaitingHumanClaim = false
            game.humanChiOptions = emptyList()
            pendingDiscard = null
            selectedIndex = null
            val (kongSeat, tile) = pk
            val aiRob = firstRonSeat(kongSeat, tile, includeHuman = false, aboutKong = true)
            if (aiRob >= 0) {
                game.declareWin(aiRob, tile, false, true, game.wall.isEmpty(), loserSeat = kongSeat)
                refreshAll()
                handleEnd()
                return
            }
            // 无人抢杠：继续完成加杠补牌，并在同一个电脑回合继续行牌
            game.pendingClaim = true
            game.doBuGang(kongSeat, tile)
            refreshAll()
            if (game.phase == McrMahjongGame.OVER) { handleEnd(); return }
            val gen = generation
            lifecycleScope.launch { drive(gen) }
            return
        }
        val from = game.claimFrom
        val tile = game.claimTile
        game.awaitingHumanClaim = false
        game.humanChiOptions = emptyList()
        pendingDiscard = from to tile
        selectedIndex = null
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

    private fun firstRonSeat(discarder: Int, tile: Int, includeHuman: Boolean, aboutKong: Boolean = false): Int {
        if (game.phase != McrMahjongGame.PLAYING) return -1
        for (step in 1..3) {
            val seat = (discarder + step) % 4
            if (seat == discarder) continue
            if (seat == 0 && !includeHuman) continue
            val r = game.computeWin(seat, tile, false, aboutKong, game.wall.isEmpty())
            if (r.total >= 8) return seat
        }
        return -1
    }

    private fun tryAiRon(discarder: Int, tile: Int, gen: Int): Boolean {
        if (gen != generation) return false
        if (game.phase != McrMahjongGame.PLAYING) return false
        val seat = firstRonSeat(discarder, tile, includeHuman = false)
        if (seat >= 0) {
            game.declareWin(seat, tile, false, false, game.wall.isEmpty(), loserSeat = discarder)
            refreshAll()
            return true
        }
        return false
    }

    private data class AiClaim(
        val seat: Int,
        val type: String,
        val res: JSONObject,
        val hasCouple: Boolean,
        val hasTriple: Boolean,
        val hasChi: Boolean,
        val chiOptions: List<List<Int>>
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

    private fun tryLocalAiClaim(discarder: Int, tile: Int, gen: Int): Boolean {
        if (gen != generation || game.phase != McrMahjongGame.PLAYING) return false
        // 荣和优先
        val huSeat = firstRonSeat(discarder, tile, includeHuman = false)
        if (huSeat >= 0) {
            game.declareWin(huSeat, tile, false, false, game.wall.isEmpty(), loserSeat = discarder)
            refreshAll()
            return true
        }
        var gangSeat = -1
        var pengSeat = -1
        var chiSeat = -1
        var chiOption: List<Int>? = null
        for (step in 1..3) {
            val seat = (discarder + step) % 4
            if (seat == 0 || seat == discarder) continue
            val hand = game.hands[seat]
            val mc = game.melds[seat].size
            val before = MahjongShanten.shanten(hand, mc)
            if (gangSeat < 0 && game.canGang(seat, tile) && game.wall.isNotEmpty()) {
                val afterHand = handWithout(hand, tile, 3)
                val after = MahjongShanten.shanten(afterHand, mc + 1)
                if (after <= before) gangSeat = seat
            }
            if (pengSeat < 0 && game.canPeng(seat, tile)) {
                val afterHand = handWithout(hand, tile, 2)
                // 碰后 11 张（或副露更多时 3n+2 张）还要打一张，必须按打完后真实向听数比较。
                val after = MahjongShanten.bestShantenAfterDiscard(afterHand, mc + 1)
                if (after < before) pengSeat = seat
            }
            if (chiSeat < 0) {
                val opts = game.canChi(seat, tile)
                var bestOpt: List<Int>? = null
                var bestAfter = 99
                for (opt in opts) {
                    val rem = ArrayList(hand)
                    var ok = true
                    for (t in opt) {
                        if (t == tile) continue
                        if (!rem.remove(t)) { ok = false; break }
                    }
                    if (!ok) continue
                    val after = MahjongShanten.bestShantenAfterDiscard(rem, mc + 1)
                    if (after < before && after < bestAfter) {
                        bestAfter = after
                        bestOpt = opt
                    }
                }
                if (bestOpt != null) {
                    chiSeat = seat
                    chiOption = bestOpt
                }
            }
        }
        return when {
            gangSeat >= 0 -> {
                game.doGang(gangSeat, tile, discarder)
                game.current = gangSeat
                refreshAll()
                true
            }
            pengSeat >= 0 -> {
                game.doPeng(pengSeat, tile, discarder)
                game.current = pengSeat
                refreshAll()
                true
            }
            chiSeat >= 0 && chiOption != null -> {
                game.doChi(chiSeat, chiOption, tile, discarder)
                game.current = chiSeat
                refreshAll()
                true
            }
            else -> false
        }
    }

    private suspend fun tryAiClaimAndExecute(discarder: Int, tile: Int, gen: Int): Boolean {
        if (gen != generation) return false
        if (game.phase != McrMahjongGame.PLAYING) return false
        // 未启用后端时也要有本地兜底，否则 AI 永远不会吃/碰/杠
        if (!RemoteEngineClient.isEnabled(this)) return tryLocalAiClaim(discarder, tile, gen)
        val candidates = ArrayList<AiClaim>()
        for (step in 1..3) {
            val seat = (discarder + step) % 4
            if (seat == 0 || seat == discarder) continue
            // 只有具备基本吃碰杠条件才询问后端，减少无效请求
            val hasCouple = game.canPeng(seat, tile)
            val hasTriple = game.canGang(seat, tile)
            val chiOptions = game.canChi(seat, tile)
            if (!hasCouple && !hasTriple && chiOptions.isEmpty()) continue
            val body = game.aiStateRequest(
                seat = seat,
                action = "discard",
                winTile = tile,
                lastDiscard = tile,
                lastDiscarder = discarder,
                aboutKong = false,
                wallLast = game.wall.isEmpty()
            )
            val res = RemoteEngineClient.mahjongMcr(this, body)
            if (gen != generation) return false
            if (res == null) continue
            val type = res.optString("type", "")
            if (type == "hu" || type == "peng" || type == "gang" || type == "chi") {
                candidates.add(AiClaim(seat, type, res, hasCouple, hasTriple, chiOptions.isNotEmpty(), chiOptions))
            }
        }
        // 国标优先级：胡 > 碰/杠 > 吃；同级按逆时针最近的玩家优先
        val chosen = candidates.firstOrNull { claim ->
            claim.type == "hu" && game.computeWin(claim.seat, tile, false, false, game.wall.isEmpty()).total >= 8
        } ?: candidates.firstOrNull { it.type == "gang" && it.hasTriple }
            ?: candidates.firstOrNull { it.type == "peng" && it.hasCouple }
            ?: candidates.firstOrNull { it.type == "chi" && it.hasChi }
            ?: return false
        val seat = chosen.seat
        when (chosen.type) {
            "hu" -> {
                game.declareWin(seat, tile, false, false, game.wall.isEmpty(), loserSeat = discarder)
                refreshAll()
                return true
            }
            "peng" -> {
                game.doPeng(seat, tile, discarder)
                game.current = seat
                refreshAll()
                return true
            }
            "gang" -> {
                game.doGang(seat, tile, discarder)
                game.current = seat
                refreshAll()
                return true
            }
            "chi" -> {
                val res = chosen.res
                val consumed = res.optJSONArray("consumed")
                val option = ArrayList<Int>()
                option.add(tile)
                if (consumed != null) for (i in 0 until consumed.length()) option.add(consumed.optInt(i, -1))
                val sorted = option.filter { it in 0 until 34 }.sorted()
                if (sorted.size == 3 && chosen.chiOptions.any { it.toSet() == sorted.toSet() }) {
                    game.doChi(seat, sorted, tile, discarder)
                    game.current = seat
                    refreshAll()
                    return true
                }
            }
        }
        return false
    }

    private suspend fun chooseAiDiscard(seat: Int, gen: Int): Int {
        val hand = game.hands[seat]
        if (hand.isEmpty()) return 0
        if (RemoteEngineClient.isEnabled(this)) {
            val action = if (game.pendingClaim && game.drawn[seat] < 0) "after_meld" else "draw"
            val winTile = if (action == "draw") game.drawn[seat] else -1
            val body = game.aiStateRequest(
                seat = seat,
                action = action,
                winTile = winTile,
                aboutKong = game.afterKong,
                wallLast = game.lastDrawWasWallLast
            )
            aiBusy = true
            val res = RemoteEngineClient.mahjongMcr(this, body)
            aiBusy = false
            if (res != null && gen == generation) {
                val type = res.optString("type", "")
                val t = res.optInt("tile", -1)
                if (type == "play" && t in hand) {
                    engineNote = "MCR kdens3（后端）"
                    return t
                }
                val eng = res.optString("engine", "")
                if (eng.isNotEmpty()) engineNote = eng
            }
        }
        engineNote = "本地兜底 AI（向听+进张）"
        return MahjongTiles.chooseLocalDiscard(hand, game.melds[seat].size, visibleCounts())
    }

    private suspend fun drive(gen: Int) {
        if (aiRunning) return
        aiRunning = true
        try {
            while (gen == generation && game.phase == McrMahjongGame.PLAYING) {
                if (game.awaitingHumanClaim) break
                val pd = pendingDiscard
                if (pd != null) {
                    pendingDiscard = null
                    val (discarder, tile) = pd
                    // 人类已经按过「过」，这里只处理电脑的荣和/吃碰杠
                    if (tryAiRon(discarder, tile, gen)) break
                    if (tryAiClaimAndExecute(discarder, tile, gen)) {
                        if (gen != generation) break
                        refreshAll()
                        continue
                    }
                    if (gen != generation) break
                    game.current = (discarder + 1) % 4
                    game.afterKong = false
                    refreshAll()
                    continue
                }
                val seat = game.current
                if (seat == 0) {
                    if (!game.humanJustDrew && !game.pendingClaim) {
                        game.draw(0)
                        refreshAll()
                    }
                    break
                }
                // 电脑回合：摸牌（除非是吃碰后直接出牌，或恢复时已经摸过牌）
                if (!game.pendingClaim && game.drawn[seat] < 0) {
                    game.draw(seat)
                    if (game.phase == McrMahjongGame.OVER) { refreshAll(); break }
                }
                // 电脑自摸 / 暗杠 / 加杠（能胡必胡，能杠必杠）
                var selfLoop = true
                while (selfLoop && game.phase == McrMahjongGame.PLAYING) {
                    val d = game.drawn[seat]
                    if (d >= 0) {
                        val r = game.computeWin(seat, d, true, game.afterKong, game.lastDrawWasWallLast)
                        if (r.total >= 8) {
                            game.declareWin(seat, d, true, game.afterKong, game.lastDrawWasWallLast)
                            refreshAll()
                            break
                        }
                        val ag = game.findAnGang(seat)
                        if (ag != null) {
                            game.doAnGang(seat, ag)
                            if (game.phase == McrMahjongGame.OVER) { refreshAll(); break }
                            refreshAll()
                            continue
                        }
                        val bg = game.findBuGang(seat)
                        if (bg != null) {
                            val rob = firstRonSeat(seat, bg, includeHuman = true, aboutKong = true)
                            if (rob == 0) {
                                pendingKakan = seat to bg
                                promptHumanClaim(bg, seat, true, false, false, emptyList())
                                selfLoop = false
                                break
                            }
                            if (rob > 0) {
                                game.declareWin(rob, bg, false, true, game.wall.isEmpty(), loserSeat = seat)
                                refreshAll()
                                break
                            }
                            game.doBuGang(seat, bg)
                            if (game.phase == McrMahjongGame.OVER) { refreshAll(); break }
                            refreshAll()
                            continue
                        }
                    }
                    selfLoop = false
                }
                if (game.awaitingHumanClaim) break
                if (game.phase == McrMahjongGame.OVER) break
                val tile = chooseAiDiscard(seat, gen)
                if (gen != generation) break
                game.discard(seat, tile)
                game.pendingClaim = false
                refreshAll()
                if (gen != generation) break
                // 电脑出牌后：按逆时针顺序判定荣和（人类与电脑共同参与，距离出牌者更近者优先）
                val ronSeat = firstRonSeat(seat, tile, includeHuman = true)
                if (ronSeat == 0) {
                    promptHumanClaim(tile, seat, true, false, false, emptyList())
                    break
                }
                if (ronSeat > 0) {
                    game.declareWin(ronSeat, tile, false, false, game.wall.isEmpty(), loserSeat = seat)
                    refreshAll()
                    break
                }
                val peng = game.canPeng(0, tile)
                val gang = game.canGang(0, tile)
                val chi = game.canChi(0, tile)
                if (peng || gang || chi.isNotEmpty()) {
                    promptHumanClaim(tile, seat, false, peng, gang, chi)
                    break
                }
                if (tryAiClaimAndExecute(seat, tile, gen)) {
                    if (gen != generation) break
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
            if (game.phase == McrMahjongGame.OVER) handleEnd()
        }
    }

    private fun handleEnd() {
        if (ended) return
        ended = true
        val text = if (game.winner < 0) game.roundOverText.ifEmpty { "流局" } else game.roundOverText
        tvStatus.text = text
        toast(text.lineSequence().firstOrNull() ?: text)
    }

    private fun refreshAll() {
        tvAI1.text = "南家 · 手牌${game.hands[1].size} · 副露 ${meldsText(1)}\n弃牌 ${riverText(1)}"
        tvAI2.text = "西家 · 手牌${game.hands[2].size} · 副露 ${meldsText(2)}\n弃牌 ${riverText(2)}"
        tvAI3.text = "北家 · 手牌${game.hands[3].size} · 副露 ${meldsText(3)}\n弃牌 ${riverText(3)}"

        val wallTxt = "牌墙 ${game.wall.size}"
        val turnTxt = if (game.current == 0) "你的回合" else "${game.seatName(game.current)}回合"
        if (game.lastDiscard in 0..33) {
            lastTileSmall.visibility = View.VISIBLE
            lastTileSmall.setTile(game.lastDiscard, false)
        } else {
            lastTileSmall.visibility = View.GONE
        }
        tvStatus.text = when {
            game.phase == McrMahjongGame.OVER && game.winner < 0 -> game.roundOverText.ifEmpty { "流局" }
            game.phase == McrMahjongGame.OVER -> game.roundOverText
            game.awaitingHumanClaim -> "可以响应 ${MahjongTiles.name(game.claimTile)}：胡/杠/碰/吃/过"
            activeDiscard() -> "轮到你出牌：点选一张牌后按「打出」"
            else -> "$turnTxt · $wallTxt"
        }
        tvNote.text = game.lastActionNote
        tvInfo.text = buildString {
            append("国标麻将（无花牌 · 8番起和）\n")
            append("AI：$engineNote · 牌墙 ${game.wall.size}\n")
            append("你的副露：${meldsText(0)}\n")
            append("你的弃牌：${riverText(0)}")
            val self = if (activeDiscard() && game.drawn[0] >= 0) humanSelfWin() else null
            if (self != null) append("\n当前可自摸：${self.total}番")
        }

        val active = activeDiscard()
        if (!active) selectedIndex = null
        refreshHand(active)

        val selfGangAvailable = active && game.drawn[0] >= 0 && (game.findAnGang(0) != null || game.findBuGang(0) != null)
        btnDiscard.isEnabled = active && selectedIndex != null
        btnChi.isEnabled = game.phase == McrMahjongGame.PLAYING && game.awaitingHumanClaim && game.humanChiOptions.isNotEmpty()
        btnPeng.isEnabled = game.phase == McrMahjongGame.PLAYING && game.awaitingHumanClaim && game.humanCanPeng
        btnGang.isEnabled = (game.phase == McrMahjongGame.PLAYING && game.awaitingHumanClaim && game.humanCanGang) || selfGangAvailable
        btnWin.isEnabled = game.phase == McrMahjongGame.PLAYING &&
            ((game.awaitingHumanClaim && game.humanCanHu) || (active && game.drawn[0] >= 0 && humanSelfWin() != null))
        btnSkip.isEnabled = game.phase == McrMahjongGame.PLAYING && game.awaitingHumanClaim
        for (b in listOf(btnChi, btnPeng, btnGang, btnWin, btnSkip, btnDiscard, btnRestart)) {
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
        val lift = PopularUi.dp(this@McrMahjongActivity, if (land) 7 else 8).toFloat()
        for (i in hand.indices) {
            val tile = hand[i]
            val sel = selectedIndex == i
            val view = MahjongTileView(this).apply {
                setTile(tile, sel)
                layoutParams = LinearLayout.LayoutParams(
                    PopularUi.dp(this@McrMahjongActivity, tw), PopularUi.dp(this@McrMahjongActivity, th)
                ).apply { setMargins(PopularUi.dp(this@McrMahjongActivity, 1), 0, PopularUi.dp(this@McrMahjongActivity, 1), 0) }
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