package com.example.xiangqi

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import androidx.annotation.RawRes

/**
 * 中国象棋用到的全部音效。
 *
 * 资源都是 22.05kHz / 单声道 / 16-bit PCM WAV，放在 res/raw 下：
 * - 走子、吃子：开源项目「象棋鱼」实录木质棋子声（MIT）
 * - “吃”“将军”：开源项目 xiangqi-android 的人声录音（MIT）
 * - “绝杀”：开源项目「象棋鱼」的将死人声录音（MIT）
 *
 * [durationMs] 为裁剪过空白后的实际时长（向上取整），用于串接“吃”和“将军”两段人声。
 */
enum class XiangqiSoundClip(@param:RawRes val resId: Int, val durationMs: Long) {
    BOARD_MOVE(R.raw.xiangqi_move, 80L),
    BOARD_CAPTURE(R.raw.xiangqi_capture, 280L),
    VOICE_CAPTURE(R.raw.xiangqi_eat, 240L),
    VOICE_CHECK(R.raw.xiangqi_check, 490L),
    VOICE_CHECKMATE(R.raw.xiangqi_checkmate, 570L);

    val isVoice: Boolean
        get() = this == VOICE_CAPTURE || this == VOICE_CHECK || this == VOICE_CHECKMATE
}

/** 一条待播放的音效及其相对本次走子的延迟（毫秒）。 */
data class XiangqiSoundCue(val clip: XiangqiSoundClip, val delayMs: Long)

/**
 * 纯逻辑的播放编排：先响棋子落盘/吃子声，再依次播报人声提示。
 * 单独拆出来便于单元测试覆盖各种“吃 / 将军 / 绝杀”组合。
 */
object XiangqiSoundPlanner {
    // 音频本身已经裁掉前导静音（落盘声约 5ms 起响），人声稍后 80ms 接入即可，
    // 既不会盖住落子声，又能让“吃 / 将军 / 绝杀”跟手。
    private const val BOARD_TO_VOICE_DELAY_MS = 80L
    private const val VOICE_GAP_MS = 40L

    fun plan(captured: Boolean, inCheck: Boolean, checkmate: Boolean): List<XiangqiSoundCue> {
        val cues = ArrayList<XiangqiSoundCue>(3)
        cues += XiangqiSoundCue(
            if (captured) XiangqiSoundClip.BOARD_CAPTURE else XiangqiSoundClip.BOARD_MOVE,
            0L
        )
        var nextAt = BOARD_TO_VOICE_DELAY_MS
        if (captured) {
            cues += XiangqiSoundCue(XiangqiSoundClip.VOICE_CAPTURE, nextAt)
            nextAt += XiangqiSoundClip.VOICE_CAPTURE.durationMs + VOICE_GAP_MS
        }
        when {
            // 绝杀是最高优先级结果：只报“绝杀”，不再重复报“将军”。
            checkmate -> cues += XiangqiSoundCue(XiangqiSoundClip.VOICE_CHECKMATE, nextAt)
            inCheck -> cues += XiangqiSoundCue(XiangqiSoundClip.VOICE_CHECK, nextAt)
        }
        return cues
    }
}

/**
 * 中国象棋音频播放器：SoundPool 低延迟播放短音效，Handler 负责任务排队。
 * 不再使用系统 TTS；音量跟随主菜单的“游戏音效音量”设置。
 */
class XiangqiSoundPlayer(context: Context) {

    private val appContext = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val pool: SoundPool
    private val sampleIds = HashMap<XiangqiSoundClip, Int>()
    private val loaded = HashSet<XiangqiSoundClip>()
    private var currentVoiceStream = 0
    private var released = false
    private var warmedUp = false

    init {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        pool = SoundPool.Builder()
            .setMaxStreams(6)
            .setAudioAttributes(attrs)
            .build()
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status != 0) return@setOnLoadCompleteListener
            val clip = sampleIds.entries.firstOrNull { it.value == sampleId }?.key
                ?: return@setOnLoadCompleteListener
            loaded += clip
            if (!warmedUp && loaded.size == XiangqiSoundClip.values().size) warmUp()
        }
        for (clip in XiangqiSoundClip.values()) {
            sampleIds[clip] = pool.load(appContext, clip.resId, 1)
        }
    }

    /**
     * 走子后调用：按 [XiangqiSoundPlanner] 的顺序播放落子声和人声。
     * 新走子会取消上一步尚未播完的排队语音，避免叠音。
     */
    fun playMove(captured: Boolean, inCheck: Boolean, checkmate: Boolean, volume: Float) {
        if (released) return
        handler.removeCallbacksAndMessages(null)
        stopVoice()
        val vol = volume.coerceIn(0f, 1f)
        if (vol <= 0f) return
        for (cue in XiangqiSoundPlanner.plan(captured, inCheck, checkmate)) {
            if (cue.delayMs <= 0L) {
                playNow(cue.clip, vol)
            } else {
                handler.postDelayed({
                    if (!released) playNow(cue.clip, vol)
                }, cue.delayMs)
            }
        }
    }

    private fun playNow(clip: XiangqiSoundClip, volume: Float) {
        if (released || clip !in loaded) return
        val id = sampleIds[clip] ?: return
        if (clip.isVoice) {
            if (currentVoiceStream != 0) pool.stop(currentVoiceStream)
            val stream = pool.play(id, volume, volume, 1, 0, 1f)
            if (stream != 0) currentVoiceStream = stream
        } else {
            pool.play(id, volume, volume, 0, 0, 1f)
        }
    }

    /** 全部音效加载完后，先用 0 音量走一次播放/停止，让系统提前建好音频通道，避免第一步棋才初始化。 */
    private fun warmUp() {
        if (warmedUp || released) return
        warmedUp = true
        val id = sampleIds[XiangqiSoundClip.BOARD_MOVE] ?: return
        val stream = pool.play(id, 0f, 0f, 0, 0, 1f)
        if (stream != 0) pool.stop(stream)
    }

    private fun stopVoice() {
        if (currentVoiceStream != 0) {
            pool.stop(currentVoiceStream)
            currentVoiceStream = 0
        }
    }

    /** 页面暂停/切到后台时停止排队与正在播放的提示音（不释放 SoundPool）。 */
    fun stop() {
        if (released) return
        handler.removeCallbacksAndMessages(null)
        stopVoice()
    }

    /** 页面销毁时释放 SoundPool 与 Handler 任务。 */
    fun release() {
        if (released) return
        released = true
        handler.removeCallbacksAndMessages(null)
        stopVoice()
        pool.release()
    }
}