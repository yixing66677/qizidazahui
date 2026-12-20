package com.example.xiangqi

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * 隐私合规引导页。
 *
 * 首次启动时展示（同意后记住，之后不再出现）。本应用为本地离线棋类对战工具，
 * 不申请短信/通话/通讯录/位置/录音/相机等敏感权限，仅用于向用户说明数据收集范围。
 * 同意 → 进入主菜单；不同意 → 退出应用。
 */
class PrivacyActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 已同意过则直接进入主菜单
        val sp = getSharedPreferences("privacy", Context.MODE_PRIVATE)
        if (sp.getBoolean("agreed", false)) {
            startActivity(Intent(this, MainMenuActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_privacy)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val base = (24 * resources.displayMetrics.density).toInt()
            v.setPadding(bars.left + base, bars.top + base, bars.right + base, bars.bottom + base)
            insets
        }

        findViewById<TextView>(R.id.btnAgree).setOnClickListener {
            sp.edit().putBoolean("agreed", true).apply()
            startActivity(Intent(this, MainMenuActivity::class.java))
            finish()
        }
        findViewById<TextView>(R.id.btnDisagree).setOnClickListener {
            Toast.makeText(this, "需同意后方可使用本应用", Toast.LENGTH_SHORT).show()
        }

        setupLegalLinks()
    }

    /** 将“《用户协议》《隐私政策》”设为蓝色可点击，分别跳转文档页。 */
    private fun setupLegalLinks() {
        val tv = findViewById<TextView>(R.id.legalText)
        val full = com.example.xiangqi.i18n.I18n.tr(this, "详情请查看《用户协议》与《隐私政策》。")
        val sp = SpannableString(full)
        val blue = Color.parseColor("#1A73E8")
        fun link(zhText: String, zhTitle: String, zhContent: String) {
            val text = com.example.xiangqi.i18n.I18n.tr(this, zhText)
            val start = full.indexOf(text)
            if (start < 0) return
            val end = start + text.length
            sp.setSpan(ForegroundColorSpan(blue), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(object : ClickableSpan() {
                override fun onClick(widget: View) {
                    startActivity(Intent(this@PrivacyActivity, DocActivity::class.java)
                        .putExtra(DocActivity.EXTRA_TITLE, com.example.xiangqi.i18n.I18n.tr(this@PrivacyActivity, zhTitle))
                        .putExtra(DocActivity.EXTRA_CONTENT, com.example.xiangqi.i18n.I18n.tr(this@PrivacyActivity, zhContent)))
                }
            }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        link("《用户协议》", "用户协议", "1. 本APP免费。\n2. 禁止把APP改为收费软件。")
        link("《隐私政策》", "隐私政策", "1. 本APP纯本地运行，不会收集任何用户信息。")
        tv.text = sp
        tv.movementMethod = LinkMovementMethod.getInstance()
    }
}
