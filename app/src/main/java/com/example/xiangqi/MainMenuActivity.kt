package com.example.xiangqi

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.example.xiangqi.core.GameCatalog
import com.example.xiangqi.core.GameInfo
import com.example.xiangqi.core.MenuSearch
import com.example.xiangqi.core.MenuSearchEntry
import com.example.xiangqi.core.MenuSection
import com.example.xiangqi.games.popular.PopularUi
import com.example.xiangqi.i18n.I18n
import com.example.xiangqi.i18n.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.example.xiangqi.i18n.I18nAlertDialog as AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.xiangqi.core.engine.EngineRuntime
import com.example.xiangqi.core.engine.RemoteEngineClient
import java.util.concurrent.Executors

/**
 * 主菜单：棋种选择入口。
 *
 * 中国象棋直接进入对局界面；其余棋种随后续阶段逐个接入，未接入者先给出占位提示。
 */
class MainMenuActivity : AppCompatActivity() {

    private companion object {
        const val STATE_SEARCH = "menu_search_query"
    }

    private var musicVol: Float = 0.5f
    private var sfxVol: Float = 0.8f
    private lateinit var allSearchEntries: List<MenuSearchEntry>
    private lateinit var menuScroll: ScrollView
    private lateinit var etMenuSearch: EditText
    private var lastSearchQuery: String? = null
    private val pickAudio = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) playBgm(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main_menu)

        // 避免底部按钮与系统导航栏重叠（保留原 16dp 内边距）
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val base = (16 * resources.displayMetrics.density).toInt()
            v.setPadding(bars.left + base, bars.top + base, bars.right + base, bars.bottom + base)
            insets
        }

        // 主界面：动态生成所有"配备 AI 引擎"的棋种入口（2 列宫格）
        allSearchEntries = buildSearchEntries()
        menuScroll = findViewById(R.id.menuScroll)
        etMenuSearch = findViewById(R.id.etMenuSearch)
        buildAiGameMenu()
        setupMenuSearch(savedInstanceState?.getString(STATE_SEARCH))

        // 其他棋种：棋盘与策略棋类入口
        findViewById<TextView>(R.id.btnOtherGames).setOnClickListener {
            startActivity(Intent(this, com.example.xiangqi.games.OtherGamesActivity::class.java))
        }

        // 其他游戏：斗地主、麻将、21点等热门休闲游戏入口
        findViewById<TextView>(R.id.btnPopularGames).setOnClickListener {
            startActivity(Intent(this, com.example.xiangqi.games.popular.PopularGamesActivity::class.java))
        }

        // 切换语言（英文资源待启用后生效）
        findViewById<TextView>(R.id.btnLang).setOnClickListener { toggleLanguage() }

        // 公告
        findViewById<TextView>(R.id.btnNotice).setOnClickListener { showNotice() }

        // 全局后端推理入口（主界面右上角）
        findViewById<TextView>(R.id.btnBackend).setOnClickListener { showBackendDialog() }
        findViewById<TextView>(R.id.btnOnline).setOnClickListener {
            startActivity(Intent(this, com.example.xiangqi.online.OnlineLobbyActivity::class.java))
        }
        refreshBackendButton()

        // 音乐 / 音量（左侧小块）
        musicVol = Prefs.loadMusicVol(this)
        sfxVol = Prefs.loadSfxVol(this)
        BgmPlayer.setVolume(musicVol)
        findViewById<TextView>(R.id.btnBgm).setOnClickListener {
            try { pickAudio.launch(arrayOf("audio/*")) } catch (e: Exception) { toast("无法打开文件选择器") }
        }
        findViewById<TextView>(R.id.btnVolume).setOnClickListener { showVolumeDialog() }
    }

    override fun onResume() {
        super.onResume()
        refreshBackendButton()
    }

    private fun refreshBackendButton() {
        val btn = findViewById<TextView>(R.id.btnBackend)
        val url = RemoteEngineClient.backendUrl(this)
        if (RemoteEngineClient.isValidUrl(url)) {
            val host = url.removePrefix("http://").removePrefix("https://").trimEnd('/')
            btn.text = getString(R.string.backend_connected_short, host)
            btn.textSize = 11f
        } else {
            btn.text = getString(R.string.btn_backend)
            btn.textSize = 12f
        }
    }

    private fun showBackendDialog() {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val ll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(14), dp(22), dp(10))
        }
        ll.addView(TextView(this).apply {
            text = "填写后端推理地址（http:// 或 https://），留空则使用手机本地 AI 引擎。\n" +
                "填写后：中国象棋、国际象棋、将棋、围棋、五子棋/连珠、黑白棋、Fairy 变体、Scan 跳棋、四子棋、六子棋都改走电脑后端，不再启动本地引擎。"
            textSize = 13f
            setTextColor(Color.parseColor("#333333"))
        })
        val input = EditText(this).apply {
            hint = "例如 http://192.168.1.55:8765"
            setText(Prefs.loadBackendUrl(this@MainMenuActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            textSize = 15f
            setPadding(dp(10), dp(12), dp(10), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10); bottomMargin = dp(8) }
        }
        ll.addView(input)
        val status = TextView(this).apply {
            text = "提示：电脑运行 backend\\启动后端.bat，手机和电脑连同一个 Wi-Fi。"
            textSize = 12f
            setTextColor(Color.parseColor("#666666"))
            setPadding(0, 0, 0, dp(10))
        }
        ll.addView(status)

        fun btn(label: String): TextView = TextView(this).apply {
            text = label
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = getDrawable(R.drawable.btn_action)
            setPadding(dp(4), dp(10), dp(4), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(2); marginEnd = dp(2)
            }
        }
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnTest = btn("测试连接")
        val btnSave = btn("保存")
        row1.addView(btnTest); row1.addView(btnSave)
        ll.addView(row1)
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        val btnClear = btn("清空地址")
        val btnCancel = btn("关闭")
        row2.addView(btnClear); row2.addView(btnCancel)
        ll.addView(row2)

        val dialog = AlertDialog.Builder(this)
            .setTitle("接入后端推理")
            .setView(ll)
            .setCancelable(true)
            .show()

        fun validOrNull(): String? {
            val raw = input.text.toString().trim()
            if (raw.isEmpty()) return ""
            val u = RemoteEngineClient.normalize(raw)
            if (!RemoteEngineClient.isValidUrl(u)) {
                status.text = "地址格式不对：必须以 http:// 或 https:// 开头"
                status.setTextColor(Color.RED)
                return null
            }
            val parsed = runCatching { Uri.parse(u) }.getOrNull()
            if (parsed == null || parsed.host.isNullOrBlank()) {
                status.text = "地址格式不对：请填写 IP 或域名，例如 http://192.168.1.55:8765"
                status.setTextColor(Color.RED)
                return null
            }
            return u
        }

        btnTest.setOnClickListener {
            val u = validOrNull() ?: return@setOnClickListener
            if (u.isEmpty()) {
                status.text = "地址为空：保存后将使用手机本地 AI"
                status.setTextColor(Color.parseColor("#666666"))
                return@setOnClickListener
            }
            btnTest.isEnabled = false
            status.text = "正在连接后端…"
            status.setTextColor(Color.parseColor("#666666"))
            Executors.newSingleThreadExecutor().execute {
                var msg = ""
                var ok = false
                try {
                    msg = RemoteEngineClient.testConnection(u)
                    ok = true
                } catch (e: Exception) {
                    msg = "连接失败：${e.message ?: e.javaClass.simpleName}"
                    ok = false
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    btnTest.isEnabled = true
                    status.text = msg
                    status.setTextColor(if (ok) Color.parseColor("#1B7F3B") else Color.RED)
                }
            }
        }

        btnSave.setOnClickListener {
            val u = validOrNull() ?: return@setOnClickListener
            Prefs.saveBackendUrl(this, u)
            refreshBackendButton()
            if (u.isEmpty()) {
                toast("已清空后端地址，原生引擎棋种恢复使用本地 AI")
            } else {
                toast("已保存后端地址，原生引擎棋种将走后端推理")
            }
            dialog.dismiss()
        }

        btnClear.setOnClickListener {
            input.setText("")
            Prefs.saveBackendUrl(this, "")
            refreshBackendButton()
            status.text = "已清空后端地址，已恢复使用本地 AI"
            status.setTextColor(Color.parseColor("#1B7F3B"))
            toast("已清空后端地址")
        }

        btnCancel.setOnClickListener { dialog.dismiss() }
    }

    /** 组装主界面搜索条目：主界面 AI 棋种 + 其他棋种 + 其他游戏，全部支持中英文名/ID 匹配。 */
    private fun buildSearchEntries(): List<MenuSearchEntry> {
        val list = ArrayList<MenuSearchEntry>(
            GameCatalog.aiGames.size + GameCatalog.otherGames.size + GameCatalog.casualGames.size + PopularUi.games.size
        )
        fun add(info: GameInfo, section: MenuSection, subtitle: String) {
            list += MenuSearchEntry(
                id = info.id,
                rawName = info.name,
                displayName = I18n.tr(this, info.name),
                englishName = I18n.en(this, info.name),
                subtitle = subtitle,
                section = section
            )
        }
        for (info in GameCatalog.aiGames) {
            val realEngine = EngineRuntime.engineDisplayName(info.id, info.engine, EngineRuntime.isX86())
            val sub = if (info.implemented) I18n.tr(this, realEngine)
            else I18n.tr(this, "$realEngine · 待接入")
            add(info, MenuSection.AI, sub)
        }
        val otherChessLabel = getString(R.string.search_cat_other)
        for (info in GameCatalog.otherGames) {
            add(info, MenuSection.OTHER, "$otherChessLabel · ${I18n.tr(this, info.engine)}")
        }
        val otherGameLabel = getString(R.string.search_cat_popular)
        for (item in PopularUi.games) {
            list += MenuSearchEntry(
                id = item.id,
                rawName = item.name,
                displayName = I18n.tr(this, item.name),
                englishName = I18n.en(this, item.name),
                subtitle = otherGameLabel,
                section = MenuSection.POPULAR
            )
        }
        for (info in GameCatalog.casualGames) {
            add(info, MenuSection.CASUAL, "$otherGameLabel · ${I18n.tr(this, info.engine)}")
        }
        return list
    }

    private fun setupMenuSearch(savedQuery: String?) {
        etMenuSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                applyMenuSearch(s?.toString().orEmpty())
            }
        })
        etMenuSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                hideSearchKeyboard()
                true
            } else {
                false
            }
        }
        if (!savedQuery.isNullOrEmpty()) {
            etMenuSearch.setText(savedQuery)
            etMenuSearch.setSelection(savedQuery.length)
        } else {
            applyMenuSearch("")
        }
    }

    /** 输入即时筛选；只更新主界面宫格，不会自动进入任何模式。 */
    private fun applyMenuSearch(raw: String) {
        val query = raw.trim()
        if (lastSearchQuery == query) return
        lastSearchQuery = query
        val matched = if (query.isEmpty()) {
            allSearchEntries.filter { it.section == MenuSection.AI }
        } else {
            MenuSearch.filter(query, allSearchEntries)
        }
        renderGameGrid(matched, showEmptyState = query.isNotEmpty())
        menuScroll.scrollTo(0, 0)
    }

    private fun hideSearchKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(etMenuSearch.windowToken, 0)
        etMenuSearch.clearFocus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::etMenuSearch.isInitialized) {
            outState.putString(STATE_SEARCH, etMenuSearch.text?.toString().orEmpty())
        }
    }

    /** 默认显示主界面 AI 棋种宫格（按 GameCatalog.aiGames 顺序，两列一行）。 */
    private fun buildAiGameMenu() {
        renderGameGrid(allSearchEntries.filter { it.section == MenuSection.AI }, showEmptyState = false)
    }

    private fun renderGameGrid(entries: List<MenuSearchEntry>, showEmptyState: Boolean) {
        val grid = findViewById<LinearLayout>(R.id.menuGrid)
        grid.removeAllViews()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        if (entries.isEmpty()) {
            if (showEmptyState) {
                grid.addView(TextView(this).apply {
                    text = getString(R.string.menu_search_empty)
                    setTextColor(Color.parseColor("#FFE8D9B8"))
                    textSize = 15f
                    gravity = Gravity.CENTER
                    setPadding(dp(12), dp(36), dp(12), dp(36))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                })
            }
            return
        }
        for (rowItems in entries.chunked(2)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            for (entry in rowItems) {
                row.addView(createGameTile(entry, density))
            }
            if (rowItems.size == 1) {
                // 最后一行只剩一个入口时补一个等宽空位，保持两列对齐
                row.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 1f).apply {
                    setMargins((5 * density).toInt(), 0, (5 * density).toInt(), 0)
                })
            }
            grid.addView(row)
        }
    }

    private fun createGameTile(entry: MenuSearchEntry, density: Float): LinearLayout {
        fun dp(v: Int) = (v * density).toInt()
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(5), dp(5), dp(5), dp(5))
            }
            background = getDrawable(R.drawable.btn_action)
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(10), dp(6), dp(10))
            isClickable = true
            isFocusable = true
        }
        tile.addView(TextView(this).apply {
            text = entry.displayName
            setTextColor(Color.WHITE)
            textSize = 17f
            gravity = Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 2
        })
        tile.addView(TextView(this).apply {
            text = entry.subtitle
            setTextColor(Color.parseColor("#FFEFE3C2"))
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, dp(3), 0, 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        tile.setOnClickListener { launchSearchEntry(entry) }
        return tile
    }

    private fun launchSearchEntry(entry: MenuSearchEntry) {
        hideSearchKeyboard()
        when (entry.section) {
            MenuSection.AI -> launchImplementedGame(entry.id)
            MenuSection.OTHER -> launchOtherGame(entry.id)
            MenuSection.POPULAR, MenuSection.CASUAL -> launchPopularGame(entry.id)
        }
    }

    /** 与其他棋种列表一致的跳转逻辑。 */
    private fun launchOtherGame(id: String) {
        when (id) {
            "junqi" -> com.example.xiangqi.games.other.JunqiActivity.start(this)
            "jungle" -> com.example.xiangqi.games.other.JungleActivity.start(this)
            "chinese_checkers" -> com.example.xiangqi.games.other.ChineseCheckersActivity.start(this)
            "aeroplane" -> com.example.xiangqi.games.other.LudoActivity.start(this)
            "jieqi" -> com.example.xiangqi.games.other.JieqiActivity.start(this)
            "nine_mens_morris" -> com.example.xiangqi.games.other.NineMensMorrisActivity.start(this)
            "tic_tac_toe" -> com.example.xiangqi.games.other.TicTacToeActivity.start(this)
            "banqi" -> com.example.xiangqi.games.other.BanqiActivity.start(this, false)
            "banqi_god" -> com.example.xiangqi.games.other.BanqiActivity.start(this, true)
            "hex" -> com.example.xiangqi.games.other.HexActivity.start(this)
            "quoridor" -> com.example.xiangqi.games.other.QuoridorActivity.start(this)
            "oware" -> com.example.xiangqi.games.other.OwareActivity.start(this)
            "hive" -> com.example.xiangqi.games.other.HiveActivity.start(this)
            "dots_boxes" -> com.example.xiangqi.games.other.DotsAndBoxesActivity.start(this)
            "havannah" -> com.example.xiangqi.games.other.HavannahActivity.start(this)
            "pentago" -> com.example.xiangqi.games.other.PentagoActivity.start(this)
            else -> com.example.xiangqi.games.GamePlaceholderActivity.start(this, id)
        }
    }

    /** 与其他游戏列表一致的跳转逻辑（含热门休闲游戏与本地 AI 牌类/益智游戏）。 */
    private fun launchPopularGame(id: String) {
        when (id) {
            "doudizhu" -> startActivity(
                Intent(this, com.example.xiangqi.games.popular.DouDiZhuLobbyActivity::class.java)
            )
            "mahjong" -> startActivity(
                Intent(this, com.example.xiangqi.games.popular.MahjongLobbyActivity::class.java)
            )
            "blackjack" -> startActivity(
                Intent(this, com.example.xiangqi.games.popular.BlackjackActivity::class.java)
            )
            "2048" -> startActivity(
                Intent(this, com.example.xiangqi.games.popular.Game2048Activity::class.java)
            )
            "snake" -> startActivity(
                Intent(this, com.example.xiangqi.games.popular.SnakeActivity::class.java)
            )
            "minesweeper" -> startActivity(
                Intent(this, com.example.xiangqi.games.popular.MinesweeperActivity::class.java)
            )
            "tetris" -> startActivity(
                Intent(this, com.example.xiangqi.games.popular.TetrisActivity::class.java)
            )
            "spider" -> com.example.xiangqi.games.popular.SolitaireActivity.start(
                this, com.example.xiangqi.games.popular.SolitaireMode.SPIDER
            )
            "klondike" -> com.example.xiangqi.games.popular.SolitaireActivity.start(
                this, com.example.xiangqi.games.popular.SolitaireMode.KLONDIKE
            )
            "freecell" -> com.example.xiangqi.games.popular.SolitaireActivity.start(
                this, com.example.xiangqi.games.popular.SolitaireMode.FREECELL
            )
            "puzzle15" -> com.example.xiangqi.games.other.Puzzle15Activity.start(this)
            "sudoku" -> com.example.xiangqi.games.other.SudokuActivity.start(this)
            "guandan" -> com.example.xiangqi.games.other.GuandanActivity.start(this)
            "texas_holdem" -> com.example.xiangqi.games.other.TexasHoldemActivity.start(this)
            "mastermind" -> com.example.xiangqi.games.other.MastermindActivity.start(this)
            "sokoban" -> com.example.xiangqi.games.other.SokobanActivity.start(this)
            "uno" -> com.example.xiangqi.games.other.UnoActivity.start(this)
            "rubik3d" -> com.example.xiangqi.games.rubik3d.Rubik3DListActivity.start(this)
            else -> com.example.xiangqi.games.GamePlaceholderActivity.start(this, id)
        }
    }

    /** 已接入棋种：跳转到对应的对局界面。 */
    private fun launchImplementedGame(id: String) {
        // Fairy-Stockfish 系列变体统一进入通用变体对局页
        if (com.example.xiangqi.games.variant.FairyVariants.find(id) != null) {
            com.example.xiangqi.games.variant.VariantGameActivity.start(this, id)
            return
        }
        val target: Class<*>? = when (id) {
            "bughouse" -> com.example.xiangqi.games.bughouse.BughouseActivity::class.java
            "xiangqi" -> MainActivity::class.java
            "chess" -> com.example.xiangqi.games.chess.ChessActivity::class.java
            "shogi" -> com.example.xiangqi.games.shogi.ShogiActivity::class.java
            "go" -> com.example.xiangqi.games.go.GoActivity::class.java
            "reversi" -> com.example.xiangqi.games.reversi.ReversiActivity::class.java
            "gomoku" -> com.example.xiangqi.games.gomoku.GomokuActivity::class.java
            "gomoku_standard" -> {
                com.example.xiangqi.games.gomoku.GomokuActivity.start(this, 1)
                return
            }
            "renju" -> {
                com.example.xiangqi.games.gomoku.GomokuActivity.start(this, 2)
                return
            }
            "connect4" -> com.example.xiangqi.games.connect4.Connect4Activity::class.java
            "connect6" -> com.example.xiangqi.games.connect6.Connect6Activity::class.java
            "backgammon" -> com.example.xiangqi.games.backgammon.BackgammonActivity::class.java
            "malaysian" -> com.example.xiangqi.games.malaysian.MalaysianActivity::class.java
            "draughts100", "draughts64", "russian_draughts", "brazilian_draughts",
            "frisian_draughts", "losing_draughts", "killer_draughts" -> {
                com.example.xiangqi.games.draughts.DraughtsActivity.start(this, id)
                return
            }
            else -> null
        }
        if (target != null) {
            startActivity(Intent(this, target))
        } else {
            com.example.xiangqi.games.GamePlaceholderActivity.start(this, id)
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun playBgm(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            Prefs.saveMusicUri(this, uri)
            BgmPlayer.play(this, uri)
            toast("背景音乐已设置")
        } catch (e: Exception) {
            toast("背景音乐加载失败")
        }
    }

    private fun showVolumeDialog() {
        val ll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 36, 48, 12)
        }
        ll.addView(TextView(this).apply { text = "背景音乐音量"; textSize = 16f })
        val sbMusic = SeekBar(this).apply {
            max = 100
            progress = (musicVol * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    musicVol = p / 100f
                    BgmPlayer.setVolume(musicVol)
                    Prefs.saveVolumes(this@MainMenuActivity, musicVol, sfxVol)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        ll.addView(sbMusic)
        ll.addView(TextView(this).apply { text = "游戏音效音量"; textSize = 16f; setPadding(0, 24, 0, 0) })
        val sbSfx = SeekBar(this).apply {
            max = 100
            progress = (sfxVol * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    sfxVol = p / 100f
                    Prefs.saveVolumes(this@MainMenuActivity, musicVol, sfxVol)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        ll.addView(sbSfx)
        AlertDialog.Builder(this)
            .setTitle("音量设置")
            .setView(ll)
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showNotice() {
        val scroll = android.widget.ScrollView(this)
        val tv = TextView(this).apply {
            text = getString(R.string.notice_text)
            setTextColor(android.graphics.Color.parseColor("#222222"))
            setPadding(48, 24, 48, 24)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
            setLineSpacing(0f, 1.15f)
        }
        scroll.addView(tv)
        AlertDialog.Builder(this)
            .setTitle("公告")
            .setView(scroll)
            .setPositiveButton("关闭", null)
            .show()
    }

    private fun toggleLanguage() {
        val toEn = !com.example.xiangqi.i18n.I18n.isEnglish(this)
        val tag = if (toEn) "en" else "zh"
        androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
            androidx.core.os.LocaleListCompat.forLanguageTags(tag)
        )
        Toast.makeText(
            this,
            if (toEn) "Switched to English" else "已切换为中文",
            Toast.LENGTH_SHORT
        ).show()
    }
}
