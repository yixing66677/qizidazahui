package com.example.xiangqi

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.example.xiangqi.i18n.I18n

class App : Application() {

    private var startedCount = 0

    override fun onCreate() {
        super.onCreate()
        I18n.init(this)
        BgmPlayer.setVolume(Prefs.loadMusicVol(this))
        // 冷启动（含划掉后重开）：已保留的曲目从头播放
        Prefs.loadMusicUri(this)?.let { uri ->
            try {
                BgmPlayer.play(this, uri)
            } catch (e: Exception) {
                Prefs.saveMusicUri(this, null)
            }
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) { I18n.installActivity(a) }
            override fun onActivityStarted(a: Activity) {
                if (startedCount == 0) BgmPlayer.resume()
                startedCount++
            }
            override fun onActivityResumed(a: Activity) { I18n.installActivity(a) }
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {
                startedCount--
                if (startedCount == 0) BgmPlayer.pause()
            }
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }
}