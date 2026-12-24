package com.example.xiangqi.games.rubik3d

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.xiangqi.i18n.Toast
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 单个 3D 魔方游玩界面：OpenGL ES 渲染 + 拖动转层 + 底部四个小按钮。 */
class Cube3DActivity : AppCompatActivity(), Cube3DRenderer.Listener {

    companion object {
        private const val EXTRA_KEY = "cube_key"
        private const val PREFS_NAME = "cube3d_progress"
        private const val PREFS_PREFIX = "state_"
        fun start(context: Context, key: String) {
            context.startActivity(Intent(context, Cube3DActivity::class.java).putExtra(EXTRA_KEY, key))
        }
    }

    private var cubeKey = "cube_3"
    private lateinit var cubeView: Cube3DView
    private lateinit var renderer: Cube3DRenderer
    private lateinit var tvStatus: TextView
    private lateinit var btnScramble: TextView
    private lateinit var btnUndo: TextView
    private lateinit var btnReset: TextView
    private lateinit var btnHint: TextView
    private lateinit var btnAuto: TextView
    private var uiBusy = false
    private var uiAutoRunning = false
    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int): Int = (v * density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cubeKey = intent.getStringExtra(EXTRA_KEY) ?: "cube_3"
        val entry = RubikCatalog.find(cubeKey)
        if (entry.irregular && !RubikCatalog.SHOW_IRREGULAR) {
            finish()
            return
        }
        val puzzle = RubikFactory.create(cubeKey)
        val savedProgress = Cube3DStateCodec.restore(
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getString(PREFS_PREFIX + cubeKey, null),
            puzzle
        )

        window.statusBarColor = Color.parseColor("#070C15")
        window.navigationBarColor = Color.parseColor("#060A12")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#0C1626"), Color.parseColor("#060A12"))
            )
        }

        // 顶栏：左边返回，标题居中
        val topBar = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44)
            )
        }
        val btnBack = TextView(this).apply {
            text = "‹ 返回"
            textSize = 14f
            setTextColor(Color.parseColor("#D7E3F4"))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener { finish() }
        }
        topBar.addView(btnBack, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT
        ).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL })
        val tvTitle = TextView(this).apply {
            text = entry.name
            textSize = 17f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(76), 0, dp(76), 0)
        }
        topBar.addView(tvTitle, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
        val btnViewReset = TextView(this).apply {
            text = "回正"
            textSize = 13f
            setTextColor(Color.parseColor("#D7E3F4"))
            gravity = Gravity.CENTER
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { cubeView.queueEvent { renderer.requestCameraReset() } }
        }
        topBar.addView(btnViewReset, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT
        ).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL })
        root.addView(topBar)

        cubeView = Cube3DView(this, puzzle)
        renderer = cubeView.renderer
        renderer.restorePersistedProgress(savedProgress)
        renderer.listener = this
        root.addView(cubeView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        tvStatus = TextView(this).apply {
            text = defaultStatus()
            textSize = 11.5f
            setTextColor(Color.parseColor("#9DB0C9"))
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(8), dp(3), dp(8), dp(3))
        }
        root.addView(tvStatus, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        // 底部小按钮（不是大按钮）：随机打乱 / 撤销 / 还原最初形态 / 提示 / 自动还原
        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(1), dp(3), dp(5))
        }
        btnScramble = smallButton("随机打乱", 1f) { if (!uiBusy) cubeView.queueEvent { renderer.requestScramble() } }
        btnUndo = smallButton("撤销", 0.85f) { if (!uiBusy) cubeView.queueEvent { renderer.requestUndo() } }
        btnReset = smallButton("还原最初形态", 1.45f) { cubeView.queueEvent { renderer.requestReset() } }
        btnHint = smallButton("提示", 0.85f) { if (!uiBusy) cubeView.queueEvent { renderer.requestHint() } }
        btnAuto = smallButton("自动还原", 1f) { cubeView.queueEvent { renderer.requestAutoSolve() } }
        bottomRow.addView(btnScramble)
        bottomRow.addView(btnUndo)
        bottomRow.addView(btnReset)
        bottomRow.addView(btnHint)
        bottomRow.addView(btnAuto)
        root.addView(bottomRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    override fun onResume() {
        super.onResume()
        if (::cubeView.isInitialized) {
            cubeView.onResume()
            cubeView.requestRender()
        }
    }

    override fun onPause() {
        if (::renderer.isInitialized && ::cubeView.isInitialized) {
            // 让 GL 线程先停下未完成的动画并落一份完整快照；超时则退回最近一次稳定快照。
            val latch = CountDownLatch(1)
            cubeView.queueEvent {
                try {
                    renderer.flushForPause()
                } finally {
                    latch.countDown()
                }
            }
            try {
                latch.await(400, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
            }
            renderer.currentSnapshot()?.let { snapshot ->
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putString(PREFS_PREFIX + cubeKey, snapshot)
                    .commit()
            }
        }
        super.onPause()
        if (::cubeView.isInitialized) cubeView.onPause()
    }

    override fun onDestroy() {
        if (::renderer.isInitialized) renderer.listener = null
        super.onDestroy()
    }

    private fun defaultStatus(): String = when (cubeKey) {
        "square1" -> "左右拖贴纸转上下层（30°一步） · 缝隙对齐后上下拖翻转切片 · 拖空白旋转视角"
        "square2" -> "左右拖贴纸转上下层（30°一步） · 上下拖翻转半边切片 · 拖空白旋转视角"
        "skewb_diamond" -> "拖某个面附近的贴纸，绕面轴切转 120° · 拖空白旋转视角"
        "skewb_ultimate" -> "拖某个角附近的贴纸，深层切转 120° · 拖空白旋转视角"
        "master_pyraminx" -> "拖顶点转尖/浅层/宽层 120° · 拖空白旋转视角"
        "floppy" -> "拖外侧三块翻 180° · 中间块不动 · 拖空白旋转视角"
        "cuboid_123" -> "拖外层翻 180° · 三边不等长只能半转 · 拖空白旋转视角"
        "rex" -> "拖顶角附近贴纸，绕该顶角切转 120° · 拖空白旋转视角"
        "mastermorphix" -> "沿棱轴把半个魔方翻 180°（保持四面体形状） · 拖空白旋转视角"
        "bump" -> "拖贴纸转层 · 凸起面心是判断方位的关键 · 拖空白旋转视角"
        "ivy" -> "拖某个可动顶角附近的贴纸，转它周围 120° · 拖空白旋转视角"
        "gigaminx" -> "拖某个面的贴纸，绕面中心转 72° · 拖空白旋转视角"
        "fto" -> "拖某个三角面的贴纸，绕面中心转 120° · 拖空白旋转视角"
        "helicopter" -> "拖贴纸，绕最近的棱轴翻转 180° · 拖空白旋转视角"
        "curvy_copter" -> "拖贴纸，绕最近的棱轴翻转 180° · 拖空白旋转视角"
        "dogic" -> "拖角尖浅转 5 个角尖 · 拖中心块深转 5 个整面，均 72° · 拖空白旋转视角"
        "impossiball" -> "拖某个顶点圆盘附近的贴纸，绕该顶点转 72° · 拖空白旋转视角"
        "alexander_star" -> "拖某个星形顶点附近的贴纸，绕该顶点转 72° · 拖空白旋转视角"
        "dino" -> "拖某条棱的贴纸，转它附近顶角 120° · 拖空白旋转视角"
        "pyramorphix" -> "沿棱轴把半个魔方翻 180°（保持四面体形状） · 拖空白旋转视角"
        "kilominx" -> "拖某个面转 72° · 拖空白旋转视角 · 双指缩放/平移"
        "pyraminx" -> "拖小尖角只拧尖角；拖中心块或棱块转整个顶角两层 120° · 拖空白旋转视角"
        "cuboid_335", "cuboid_223", "cuboid_233", "cuboid_224", "cuboid_334" ->
            "正方形截面层转 90° · 长方形截面层翻 180° · 拖空白旋转视角"
        "cuboid_445" -> "沿 4×4 正方形截面逐层转 90° · 拖空白旋转视角"
        "skewb" -> "拖某个角附近切转 120° · 拖空白旋转视角 · 双指缩放/平移"
        "megaminx" -> "拖某个面转 72° · 拖空白旋转视角 · 双指缩放/平移"
        else -> "拖贴纸转层 · 拖空白旋转视角 · 双指缩放/平移"
    }

    private fun smallButton(text: String, weight: Float = 1f, onClick: () -> Unit): TextView {
        val bg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#3B82C4"), Color.parseColor("#1E4F8A"))
        ).apply {
            cornerRadius = dp(7).toFloat()
            setStroke(dp(1), Color.parseColor("#8CC0F2"))
        }
        return TextView(this).apply {
            this.text = text
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = bg
            setPadding(dp(2), dp(7), dp(2), dp(7))
            isClickable = true
            isFocusable = true
            maxLines = 1
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight).apply {
                setMargins(dp(2), dp(2), dp(2), dp(2))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun updateButtons() {
        for (b in arrayOf(btnScramble, btnUndo, btnHint)) {
            b.isEnabled = !uiBusy
            b.alpha = if (uiBusy) 0.55f else 1f
        }
        // 自动还原进行中保持按钮可点，作为“立即停止”开关。
        btnAuto.isEnabled = !uiBusy || uiAutoRunning
        btnAuto.alpha = if (btnAuto.isEnabled) 1f else 0.55f
        btnReset.isEnabled = true
        btnReset.alpha = 1f
    }

    override fun onCubeBusyChanged(busy: Boolean) {
        uiBusy = busy
        updateButtons()
        tvStatus.text = when {
            busy && uiAutoRunning -> "自动还原中…再点“停止还原”可立即停下"
            busy -> "转动中…"
            else -> defaultStatus()
        }
    }

    override fun onCubeAutoSolveChanged(running: Boolean) {
        uiAutoRunning = running
        btnAuto.text = if (running) "停止还原" else "自动还原"
        updateButtons()
        if (uiBusy) {
            tvStatus.text = if (running) "自动还原中…再点“停止还原”可立即停下" else "转动中…"
        }
    }

    override fun onCubeAutoStageChanged(message: String) {
        tvStatus.text = message
    }

    override fun onCubeMessage(message: String) {
        tvStatus.text = message
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    override fun onCubeSolved() {
        tvStatus.text = "已还原！"
        Toast.makeText(this, "已还原！", Toast.LENGTH_SHORT).show()
    }
}