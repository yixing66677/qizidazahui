package com.example.xiangqi

import android.content.Context
import android.net.Uri

/**
 * 应用设置持久化（SharedPreferences）。
 *
 * 保存：双方玩家类型、电脑水平深度、提示深度、红方让子、引擎线程数。
 * 启动时读回，重启 App 后配置不丢失。
 */
object Prefs {

    private const val FILE = "xiangqi_settings"

    private const val KEY_RED = "red_is_computer"
    private const val KEY_BLACK = "black_is_computer"
    private const val KEY_COMPUTER_DEPTH = "computer_depth"
    private const val KEY_HINT_DEPTH = "hint_depth"
    private const val KEY_HANDICAP = "handicap"
    private const val KEY_RED_HANDICAP = "red_handicap"
    private const val KEY_BLACK_HANDICAP = "black_handicap"
    private const val KEY_THREADS = "engine_threads"
    private const val KEY_MULTIPV = "engine_multipv"
    private const val KEY_MUSIC_VOL = "music_volume"
    private const val KEY_SFX_VOL = "sfx_volume"
    private const val KEY_MUSIC_URI = "music_uri"
    private const val KEY_BACKEND_URL = "backend_url"

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** 把当前对局配置写入持久化。 */
    fun saveGame(context: Context, game: ChessGameManager) {
        prefs(context).edit().apply {
            putBoolean(KEY_RED, game.redIsComputer)
            putBoolean(KEY_BLACK, game.blackIsComputer)
            putInt(KEY_COMPUTER_DEPTH, game.computerDepth)
            putInt(KEY_HINT_DEPTH, game.hintDepth)
            putString(KEY_RED_HANDICAP, game.redHandicap.encode())
            putString(KEY_BLACK_HANDICAP, game.blackHandicap.encode())
            apply()
        }
    }

    /** 启动时把持久化配置读回到对局管理器。 */
    fun loadIntoGame(context: Context, game: ChessGameManager) {
        val p = prefs(context)
        game.redIsComputer = p.getBoolean(KEY_RED, false)
        game.blackIsComputer = p.getBoolean(KEY_BLACK, true)
        game.computerDepth = p.getInt(KEY_COMPUTER_DEPTH, EngineLevel.ADVANCED.depth)
        game.hintDepth = p.getInt(KEY_HINT_DEPTH, EngineLevel.ADVANCED.depth)
        game.redHandicap = HandicapSel.decodeOrNull(p.getString(KEY_RED_HANDICAP, null))
            ?: HandicapSel().apply { setLegacy(p.getInt(KEY_HANDICAP, 0)) }
        game.blackHandicap = HandicapSel.decodeOrNull(p.getString(KEY_BLACK_HANDICAP, null)) ?: HandicapSel()
    }

    /** 保存引擎线程数（0 表示使用默认“全核-1”）。 */
    fun saveThreads(context: Context, threads: Int) {
        prefs(context).edit().putInt(KEY_THREADS, threads).apply()
    }

    /** 读取引擎线程数（0 表示未自定义，用默认）。 */
    fun loadThreads(context: Context): Int =
        prefs(context).getInt(KEY_THREADS, 0)

    /** 保存/读取备选招数量 MultiPV（默认 1，仅最优招）。 */
    fun saveMultiPV(context: Context, n: Int) {
        prefs(context).edit().putInt(KEY_MULTIPV, n.coerceIn(1, 5)).apply()
    }

    fun loadMultiPV(context: Context): Int =
        prefs(context).getInt(KEY_MULTIPV, 1).coerceIn(1, 5)

    /** 保存背景音乐 / 游戏音效音量（主菜单设置，各棋种共用）。 */
    fun saveVolumes(context: Context, musicVol: Float, sfxVol: Float) {
        prefs(context).edit()
            .putFloat(KEY_MUSIC_VOL, musicVol)
            .putFloat(KEY_SFX_VOL, sfxVol)
            .apply()
    }

    fun loadMusicVol(context: Context): Float =
        prefs(context).getFloat(KEY_MUSIC_VOL, 0.5f)

    fun loadSfxVol(context: Context): Float =
        prefs(context).getFloat(KEY_SFX_VOL, 0.8f)

    /** 保存选中的背景音乐 URI（null 清除），划掉 App 重开后仍可恢复曲目。 */
    fun saveMusicUri(context: Context, uri: Uri?) {
        prefs(context).edit().putString(KEY_MUSIC_URI, uri?.toString()).apply()
    }

    fun loadMusicUri(context: Context): Uri? =
        prefs(context).getString(KEY_MUSIC_URI, null)?.let(Uri::parse)

    /** 保存全局后端推理地址；空字符串表示清空，恢复使用本地 AI 引擎。 */
    fun saveBackendUrl(context: Context, url: String) {
        val v = url.trim().trimEnd('/')
        prefs(context).edit().apply {
            if (v.isEmpty()) remove(KEY_BACKEND_URL) else putString(KEY_BACKEND_URL, v)
        }
    }

    /** 读取全局后端推理地址（未配置返回空字符串）。 */
    fun loadBackendUrl(context: Context): String =
        prefs(context).getString(KEY_BACKEND_URL, "")?.trim()?.trimEnd('/') ?: ""
}
