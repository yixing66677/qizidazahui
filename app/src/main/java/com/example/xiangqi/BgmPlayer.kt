package com.example.xiangqi

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri

// 进程级单例：退后台/退出只暂停不释放，切回从暂停处继续；进程被划掉后由 App 冷启动从头播放
object BgmPlayer {

    private var player: MediaPlayer? = null
    private var vol = 0.5f

    fun play(context: Context, uri: Uri) {
        val mp = MediaPlayer()
        try {
            mp.setDataSource(context, uri)
            mp.isLooping = true
            mp.setVolume(vol, vol)
            mp.prepare()
            mp.start()
        } catch (e: Exception) {
            mp.release()
            throw e
        }
        player?.release()
        player = mp
    }

    fun pause() {
        player?.let { if (it.isPlaying) it.pause() }
    }

    fun resume() {
        player?.let { if (!it.isPlaying) it.start() }
    }

    fun setVolume(v: Float) {
        vol = v
        player?.setVolume(v, v)
    }
}