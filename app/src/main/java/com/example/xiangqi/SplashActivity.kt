package com.example.xiangqi

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity

/**
 * 启动页（Splash）。
 *
 * 进入 App 时先展示 1.5 秒：上方为应用 logo，下方为“棋子大杂烩”文字，
 * 随后自动跳转到主菜单（棋种选择）界面。
 */
class SplashActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        // 1.5 秒后进入（已同意隐私则直接主菜单，否则引导页）
        Handler(Looper.getMainLooper()).postDelayed({
            val agreed = getSharedPreferences("privacy", MODE_PRIVATE).getBoolean("agreed", false)
            val next = if (agreed) MainMenuActivity::class.java else PrivacyActivity::class.java
            startActivity(Intent(this, next))
            finish()
        }, 1500L)
    }
}
