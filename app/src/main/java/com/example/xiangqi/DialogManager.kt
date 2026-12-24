package com.example.xiangqi

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import com.example.xiangqi.i18n.I18n
import com.example.xiangqi.i18n.I18nAlertDialog as AlertDialog
import androidx.appcompat.widget.PopupMenu

/** 菜单动作枚举。 */
enum class MenuAction { FLIP, LOAD, SAVE, SETUP, RECORD, SYSTEM, ABOUT, EXIT }
/** 联机模式精简菜单：反转棋盘、查看棋谱、系统设置、软件信息、投降、聊天、退出程序。 */
enum class OnlineMenuAction { FLIP, RECORD, SYSTEM, ABOUT, SURRENDER, CHAT, EXIT }

/**
 * 选项行数据。
 *  - 循环行（isLevel=false）：点击按钮在 options 间循环，结果取 index。
 *  - 等级行（isLevel=true）：点击按钮弹出 PopupMenu（预设档 + 自定义），结果取 levelDepth/levelLabel。
 */
data class OptionRow(
    val label: String,
    val options: List<String> = emptyList(),
    var index: Int = 0,
    val isLevel: Boolean = false,
    var levelDepth: Int = EngineLevel.ADVANCED.depth,
    var levelLabel: String = EngineLevel.ADVANCED.label,
    val isPopup: Boolean = false,
    var popupValue: Int = 0,
    var popupLabels: List<String> = emptyList(),
    var popupValues: List<Int> = emptyList(),
    /** 让子行：点击弹多选列表，勾选结果直接写回 [handicap]。 */
    val isHandicap: Boolean = false,
    var handicap: HandicapSel = HandicapSel(),
    /** 该行取值变化后的回调（可用于联动其他行）。 */
    val onChanged: ((OptionRow) -> Unit)? = null
)

/**
 * 弹窗面板管理器。
 *
 * 采用“覆盖容器 + 视图栈”的方式实现弹窗：面板只覆盖棋盘区域，底部按钮（含“返回”）
 * 始终可点击，因此【返回】按钮可真实关闭弹窗、回到上一级。
 *
 * 所有面板均在代码中构建，不依赖硬编码布局 XML，样式贴近截图的蓝色按钮风格。
 */
class DialogManager(
    private val context: Context,
    private val overlay: FrameLayout
) {

    /** 面板视图栈，支持多级（如 菜单 → 软件信息）。 */
    private val stack = ArrayList<View>()

    /** 当前是否有弹窗打开。 */
    val isOpen: Boolean get() = stack.isNotEmpty()

    private val density = context.resources.displayMetrics.density

    private fun dp(v: Float): Int = (v * density).toInt()

    /** 显示一个面板（压栈）。面板自带 FrameLayout.LayoutParams（居中、宽度填满、高度自适应）。 */
    private fun push(panel: View, tag: String = "") {
        if (stack.isEmpty()) overlay.visibility = View.VISIBLE
        panel.tag = tag
        overlay.addView(panel)
        stack.add(panel)
    }

    /** 栈顶是否为菜单面板（用于【菜单】按钮 toggle 关闭）。 */
    fun topIsMenu(): Boolean = stack.isNotEmpty() && (stack.last().tag == "menu" || stack.last().tag == "online_menu")

    /**
     * 【返回】逻辑：关闭最上层面板；若无面板则返回 false。
     */
    fun back(): Boolean {
        if (stack.isEmpty()) return false
        val top = stack.removeAt(stack.size - 1)
        overlay.removeView(top)
        if (stack.isEmpty()) overlay.visibility = View.GONE
        return true
    }

    /** 关闭全部面板。 */
    fun closeAll() {
        while (back()) { }
    }

    /** 创建一个蓝色按钮 TextView。 */
    private fun blueButton(text: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            this.text = text
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.btn_action)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            minWidth = dp(140f)
            setOnClickListener { onClick() }
        }
    }

    /** 构建面板外框卡片：标题栏 + 内容 + 底部按钮。 */
    private fun card(titleIcon: String, title: String, content: LinearLayout, footer: LinearLayout?): LinearLayout {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_panel)
            val m = dp(16f)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            ).apply { setMargins(m, m, m, m) }
        }

        // 标题栏
        val titleBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_title)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        }
        val icon = TextView(context).apply {
            text = titleIcon
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        }
        val titleText = TextView(context).apply {
            text = title
            setTextColor(Color.parseColor("#222222"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            setPadding(dp(8f), 0, 0, 0)
        }
        titleBar.addView(icon)
        titleBar.addView(titleText)
        root.addView(titleBar)

        // 内容
        content.setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
        root.addView(content)

        footer?.let {
            it.setPadding(dp(16f), 0, dp(16f), dp(16f))
            root.addView(it)
        }
        return root
    }

    /**
     * 通用选项面板（新局 / 设置）。
     * @param onConfirm 确定回调，返回各行（含最新选中状态）。
     */
    fun showOptionPanel(
        title: String,
        rows: List<OptionRow>,
        maxContentHeightPx: Int = 0,
        onConfirm: (List<OptionRow>) -> Unit
    ) {
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val rowButtons = ArrayList<Pair<OptionRow, TextView>>()
        fun refreshRows() { rowButtons.forEach { (r, b) -> b.text = rowText(r) } }

        for (row in rows) {
            val line = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6f), 0, dp(6f))
            }
            val label = TextView(context).apply {
                text = row.label
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val valueBtn = blueButton(rowText(row)) {}
            valueBtn.setOnClickListener {
                if (row.isLevel) {
                    // 等级行：弹出 PopupMenu 选择
                    showLevelPopup(valueBtn, row) { valueBtn.text = rowText(row) }
                } else if (row.isHandicap) {
                    showHandicapPopup(row) { valueBtn.text = rowText(row) }
                } else if (row.isPopup) {
                    // 通用 PopupMenu 行（如围棋尺寸）
                    showValuePopup(valueBtn, row) {
                        row.onChanged?.invoke(row)
                        refreshRows()
                    }
                } else {
                    // 循环行：点击切换
                    row.index = (row.index + 1) % row.options.size
                    row.onChanged?.invoke(row)
                    refreshRows()
                }
            }
            valueBtn.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f)
            // 点左侧标题也能切换/弹出选择，避免用户以为设置项点不动。
            label.setOnClickListener { valueBtn.performClick() }
            rowButtons.add(row to valueBtn)
            line.addView(label)
            line.addView(valueBtn)
            content.addView(line)
        }

        val footer = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val ok = blueButton(context.getString(R.string.dlg_ok)) {
            closePanelFor(content)
            onConfirm(rows)
        }
        val cancel = blueButton(context.getString(R.string.dlg_cancel)) {
            closePanelFor(content)
        }
        ok.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(10f) }
        cancel.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        footer.addView(ok)
        footer.addView(cancel)

        // 横屏等高度有限的场景可给内容区加最大高度并允许滚动，避免底部确定/取消被挤出屏幕。
        val panelContent: LinearLayout = if (maxContentHeightPx > 0) {
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val scroll = object : ScrollView(context) {
                    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                        val available = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                            maxContentHeightPx
                        } else {
                            minOf(maxContentHeightPx, MeasureSpec.getSize(heightMeasureSpec))
                        }
                        val bounded = MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST)
                        super.onMeasure(widthMeasureSpec, bounded)
                    }
                }
                scroll.addView(
                    content,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.WRAP_CONTENT
                    )
                )
                addView(
                    scroll,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }
        } else {
            content
        }
        push(card("⚙", title, panelContent, footer))
    }

    /** 行当前显示文本。 */
    private fun rowText(row: OptionRow): String = when {
        row.isLevel -> row.levelLabel
        row.isHandicap -> handicapSummary(row.handicap)
        row.isPopup -> {
            val i = row.popupValues.indexOf(row.popupValue)
            if (i >= 0) row.popupLabels[i] else row.popupLabels.firstOrNull().orEmpty()
        }
        else -> row.options[row.index]
    }

    /** 通用值选择弹出菜单（如围棋尺寸 9/13/19）。 */
    private fun showValuePopup(anchor: TextView, row: OptionRow, onChanged: () -> Unit) {
        val popup = PopupMenu(context, anchor)
        row.popupLabels.forEachIndexed { i, label -> popup.menu.add(0, i, i, I18n.tr(context, label)) }
        popup.setOnMenuItemClickListener { item ->
            row.popupValue = row.popupValues[item.itemId]
            onChanged()
            true
        }
        popup.show()
    }

    // ---- 让子多选 ----

    /** 让子项：不让 + 5 类×（右/左/双），共 16 项。第 t 类起始下标 = 1 + t*3。 */
    private val handicapItemRes = intArrayOf(
        R.string.opt_none,
        R.string.hcp_rightchariot, R.string.hcp_leftchariot, R.string.hcp_2chariot,
        R.string.hcp_righthorse, R.string.hcp_lefthorse, R.string.hcp_2horse,
        R.string.hcp_rightcannon, R.string.hcp_leftcannon, R.string.hcp_2cannon,
        R.string.hcp_rightadvisor, R.string.hcp_leftadvisor, R.string.hcp_2advisor,
        R.string.hcp_rightelephant, R.string.hcp_leftelephant, R.string.hcp_2elephant
    )

    private fun handicapField(h: HandicapSel, type: Int): Int = when (type) {
        0 -> h.chariot; 1 -> h.horse; 2 -> h.cannon; 3 -> h.advisor; else -> h.elephant
    }

    private fun handicapFieldSet(h: HandicapSel, type: Int, v: Int) {
        when (type) {
            0 -> h.chariot = v; 1 -> h.horse = v; 2 -> h.cannon = v
            3 -> h.advisor = v; else -> h.elephant = v
        }
    }

    /** 第 [pos] 项的勾选状态：0 为“不让”（全空时勾选）。 */
    private fun handicapItemChecked(h: HandicapSel, pos: Int): Boolean {
        if (pos == 0) return h.isEmpty()
        val v = handicapField(h, (pos - 1) / 3)
        return when ((pos - 1) % 3) {
            0 -> v == 1 || v == 3
            1 -> v == 2 || v == 3
            else -> v == 3
        }
    }

    /** 让子行显示文本：如“右马 双炮”；全空显示“不让”。 */
    private fun handicapSummary(h: HandicapSel): String {
        if (h.isEmpty()) return context.getString(R.string.opt_none)
        val parts = ArrayList<String>()
        for (type in 0 until 5) {
            val v = handicapField(h, type)
            if (v != 0) parts.add(context.getString(handicapItemRes[1 + type * 3 + (v - 1)]))
        }
        return parts.joinToString(" ")
    }

    /**
     * 让子多选列表：可勾选多项，确认后写回 [OptionRow.handicap]（再由弹窗【确定】生效）。
     * 每类有 右X / 左X / 双X 三项，同时勾右+左等价于双。
     */
    private fun showHandicapPopup(row: OptionRow, onChanged: () -> Unit) {
        val labels = handicapItemRes.map { context.getString(it) }.toTypedArray()
        val checked = BooleanArray(labels.size) { handicapItemChecked(row.handicap, it) }
        AlertDialog.Builder(context)
            .setTitle(row.label.removeSuffix(":").trim())
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton(R.string.dlg_ok) { _, _ ->
                val h = HandicapSel()
                if (!checked[0]) {
                    for (type in 0 until 5) handicapFieldSet(h, type, checked.handicapFromChecks(type))
                }
                row.handicap = h
                onChanged()
            }
            .setNegativeButton(R.string.dlg_cancel, null)
            .show()
    }

    /** 从勾选数组读取某项（越界视为未勾）。 */
    private fun BooleanArray.isCheckedAt(i: Int): Boolean = i in indices && this[i]

    private fun BooleanArray.handicapFromChecks(type: Int): Int {
        val base = 1 + type * 3
        return when {
            isCheckedAt(base + 2) || (isCheckedAt(base) && isCheckedAt(base + 1)) -> 3
            isCheckedAt(base) -> 1
            isCheckedAt(base + 1) -> 2
            else -> 0
        }
    }

    /** 等级选择弹出菜单：预设档 + 自定义。 */
    private fun showLevelPopup(anchor: TextView, row: OptionRow, onChanged: () -> Unit) {
        val popup = PopupMenu(context, anchor)
        val levels = EngineLevel.values()
        levels.forEachIndexed { i, l -> popup.menu.add(0, i, i, I18n.tr(context, context.getString(l.labelRes))) }
        val customId = levels.size
        popup.menu.add(0, customId, customId, I18n.tr(context, context.getString(R.string.lvl_custom)))
        popup.setOnMenuItemClickListener { item ->
            if (item.itemId == customId) {
                showCustomDepthDialog { depth ->
                    row.levelDepth = depth
                    row.levelLabel = context.getString(R.string.lvl_custom) + "($depth)"
                    onChanged()
                }
            } else {
                val l = levels[item.itemId]
                row.levelDepth = l.depth
                row.levelLabel = context.getString(l.labelRes)
                onChanged()
            }
            true
        }
        popup.show()
    }

    /** 自定义 AI 等级输入框对话框。 */
    private fun showCustomDepthDialog(onOk: (Int) -> Unit) {
        val edit = EditText(context).apply {
            hint = "请输入数字（AI 搜索深度，如 20）"
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(Color.BLACK)
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(20f)
            setPadding(p, dp(8f), p, 0)
            addView(edit)
        }
        AlertDialog.Builder(context)
            .setTitle("输入AI等级")
            .setView(container)
            .setPositiveButton("确定") { _, _ ->
                val d = edit.text.toString().toIntOrNull()
                if (d != null && d in 1..128) onOk(d)
                else Toast.makeText(context, "请输入 1~128 的数字", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 系统设置面板：引擎线程数 + 备选招数量(MultiPV) 自选；showMultiPV=false 时不显示 MultiPV 行。 */
    fun showSystemSettingsPanel(
        currentThreads: Int,
        maxCores: Int,
        currentMultiPV: Int,
        onPickThreads: (Int) -> Unit,
        onPickMultiPV: (Int) -> Unit,
        showMultiPV: Boolean = true
    ) {
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        content.addView(optionLine(
            context.getString(R.string.label_threads),
            currentThreads.toString()
        ) { valueBtn ->
            val popup = PopupMenu(context, valueBtn)
            for (i in 1..maxCores) popup.menu.add(0, i - 1, i - 1, i.toString())
            popup.setOnMenuItemClickListener { item ->
                val n = item.itemId + 1
                valueBtn.text = n.toString()
                onPickThreads(n)
                true
            }
            popup.show()
        })
        if (showMultiPV) {
            content.addView(optionLine(
                context.getString(R.string.label_multipv),
                currentMultiPV.toString()
            ) { valueBtn ->
                val popup = PopupMenu(context, valueBtn)
                for (i in 1..5) popup.menu.add(0, i - 1, i - 1, i.toString())
                popup.setOnMenuItemClickListener { item ->
                    val n = item.itemId + 1
                    valueBtn.text = n.toString()
                    onPickMultiPV(n)
                    true
                }
                popup.show()
            })
        }

        val tip = TextView(context).apply {
            text = (if (showMultiPV) context.getString(R.string.tip_multipv) + "\n" else "") +
                context.getString(R.string.tip_threads, maxCores)
            setTextColor(Color.parseColor("#CCCCCC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(10f), 0, 0)
        }
        content.addView(tip)

        val footer = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val done = blueButton(context.getString(R.string.dlg_done)) { closePanelFor(content) }
        done.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        footer.addView(done)

        push(card("🛠", context.getString(R.string.menu_sys), content, footer))
    }

    /** 设置面板的一行：左标题 + 右侧蓝色下拉按钮（点击触发 [onAnchor]）。 */
    private fun optionLine(label: String, value: String, onAnchor: (TextView) -> Unit): LinearLayout {
        val line = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, dp(6f))
        }
        val labelView = TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val valueBtn = blueButton(value) {}
        valueBtn.setOnClickListener { onAnchor(valueBtn) }
        valueBtn.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f)
        line.addView(labelView)
        line.addView(valueBtn)
        return line
    }

    /** 菜单面板：最多 4 列图标宫格；各棋种可用 [hidden] 隐藏暂未支持的项，避免点了只弹“开发中”。 */
    fun showMenuPanel(hidden: Set<MenuAction> = emptySet(), onAction: (MenuAction) -> Unit) {
        val items = listOf(
            Triple(MenuAction.FLIP, "🔄", context.getString(R.string.menu_flip)),
            Triple(MenuAction.LOAD, "📂", context.getString(R.string.menu_load)),
            Triple(MenuAction.SAVE, "💾", context.getString(R.string.menu_save)),
            Triple(MenuAction.SETUP, "✏️", context.getString(R.string.menu_setup)),
            Triple(MenuAction.RECORD, "🔍", context.getString(R.string.menu_record)),
            Triple(MenuAction.SYSTEM, "🛠️", context.getString(R.string.menu_sys)),
            Triple(MenuAction.ABOUT, "ℹ️", context.getString(R.string.menu_about)),
            Triple(MenuAction.EXIT, "❌", context.getString(R.string.menu_exit))
        ).filter { it.first !in hidden }

        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        // 每行最多 4 个；不足 4 个时补占位保持图标列宽一致。
        for (rowItems in items.chunked(4)) {
            val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for ((action, icon, label) in rowItems) {
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(6f), dp(10f), dp(6f), dp(10f))
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        closePanelFor(content)
                        onAction(action)
                    }
                }
                val iconView = TextView(context).apply {
                    text = icon
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
                    gravity = Gravity.CENTER
                }
                val labelView = TextView(context).apply {
                    text = label
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(4f), 0, 0)
                }
                cell.addView(iconView)
                cell.addView(labelView)
                line.addView(cell)
            }
            repeat(4 - rowItems.size) {
                line.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
            }
            content.addView(line)
        }

        push(card("☰", context.getString(R.string.btn_menu), content, null), "menu")
    }

    /** 联机模式菜单：只保留需求中的 7 项。 */
    fun showOnlineMenuPanel(onAction: (OnlineMenuAction) -> Unit) {
        val items = listOf(
            Triple(OnlineMenuAction.FLIP, "🔄", context.getString(R.string.menu_flip)),
            Triple(OnlineMenuAction.RECORD, "🔍", context.getString(R.string.menu_record)),
            Triple(OnlineMenuAction.SYSTEM, "🛠️", context.getString(R.string.menu_sys)),
            Triple(OnlineMenuAction.ABOUT, "ℹ️", context.getString(R.string.menu_about)),
            Triple(OnlineMenuAction.SURRENDER, "🏳️", "投降"),
            Triple(OnlineMenuAction.CHAT, "💬", "聊天"),
            Triple(OnlineMenuAction.EXIT, "❌", context.getString(R.string.menu_exit))
        )
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        for (rowItems in items.chunked(4)) {
            val line = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for ((action, icon, label) in rowItems) {
                val cell = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(6f), dp(10f), dp(6f), dp(10f))
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        closePanelFor(content)
                        onAction(action)
                    }
                }
                val iconView = TextView(context).apply {
                    text = icon
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
                    gravity = Gravity.CENTER
                }
                val labelView = TextView(context).apply {
                    text = label
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(4f), 0, 0)
                }
                cell.addView(iconView)
                cell.addView(labelView)
                line.addView(cell)
            }
            repeat(4 - rowItems.size) {
                line.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
            }
            content.addView(line)
        }
        push(card("☰", "联机菜单", content, null), "online_menu")
    }

    /** 文本信息面板（软件信息 / 系统设置 / 查看棋谱）。 */
    fun showTextPanel(title: String, text: String, scrollable: Boolean = true) {
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val tv = TextView(context).apply {
            this.text = text
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setLineSpacing(0f, 1.15f)
        }
        if (scrollable) {
            val scroll = ScrollView(context).apply {
                addView(tv)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(320f)
                )
            }
            content.addView(scroll)
        } else {
            content.addView(tv)
        }
        val footer = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val ok = blueButton(context.getString(R.string.dlg_ok)) { closePanelFor(content) }
        ok.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        footer.addView(ok)
        push(card("ℹ", title, content, footer))
    }

    /** 列表选择面板（载入对局）。 */
    fun showListPanel(title: String, items: List<Pair<String, String>>, onPick: (String) -> Unit) {
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (items.isEmpty()) {
            val empty = TextView(context).apply {
                text = "暂无保存的对局"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                gravity = Gravity.CENTER
                setPadding(dp(10f), dp(20f), dp(10f), dp(20f))
            }
            content.addView(empty)
        } else {
            val scroll = ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(320f)
                )
            }
            val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            for ((value, label) in items) {
                val btn = blueButton(label) {
                    closePanelFor(content)
                    onPick(value)
                }
                btn.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(5f), 0, dp(5f)) }
                btn.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                list.addView(btn)
            }
            scroll.addView(list)
            content.addView(scroll)
        }
        val footer = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val cancel = blueButton(context.getString(R.string.dlg_cancel)) { closePanelFor(content) }
        cancel.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        footer.addView(cancel)
        push(card("📂", title, content, footer))
    }

    /** 根据内容视图找到其所属面板并关闭。 */
    private fun closePanelFor(content: View) {
        val panel = ancestorPanel(content) ?: return
        val idx = stack.indexOf(panel)
        if (idx >= 0) {
            // 关闭该面板及其之上所有面板
            while (stack.size > idx) back()
        }
    }

    private fun ancestorPanel(v: View): View? {
        var cur: View? = v
        while (cur != null && cur.parent !== overlay) cur = cur.parent as? View
        return cur
    }
}
