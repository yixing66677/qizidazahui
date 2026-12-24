package com.example.xiangqi.core.engine

import android.os.Build

/**
 * 运行架构与 x86 兼容策略。
 *
 * 目前工程只为 x86_64 提供 Fairy-Stockfish：
 *  - 中国象棋：Fairy-Stockfish + 外置 xiangqi-*.nnue（UCI_Variant=xiangqi）
 *  - 国际象棋：Fairy-Stockfish + 内置标准 NNUE（UCI_Variant=chess）
 *  - 日本将棋：Fairy-Stockfish（USI）+ 外置 shogi-*.nnue
 *  - 其他 Fairy 变体：Fairy-Stockfish
 * ARM64 继续使用原有 Pikafish / Stockfish / YaneuraOu / 其他本地引擎，不受影响。
 */
object EngineRuntime {

    const val FAIRY_LIB = "libfairy.so"
    const val PIKAFISH_LIB = "libpikafish.so"
    const val STOCKFISH_LIB = "libstockfish.so"

    const val FAIRY_ENGINE_NAME = "Fairy-Stockfish"

    /** 中国象棋 / 日本将棋 Fairy 专用权重的 assets 文件名，不能改名（引擎按文件名前缀选择变体网络）。 */
    const val XIANGQI_NNUE_ASSET = "xiangqi-c07e94a5c7cb.nnue"
    const val SHOGI_NNUE_ASSET = "shogi-9ab5e57f31d0.nnue"

    /** x86 中国象棋 / 国际象棋 / 日本将棋的独立工作目录。 */
    const val XIANGQI_X86_FAIRY_DIR = "engine_xiangqi_fairy"
    const val CHESS_X86_FAIRY_DIR = "chess_fairy_x86"
    const val SHOGI_X86_FAIRY_DIR = "shogi_fairy_x86"

    /** x86 上改用 Fairy-Stockfish 的三个棋种。 */
    private val X86_FAIRY_GAME_IDS = setOf("xiangqi", "chess", "shogi")

    /** 依据运行架构返回棋种真实引擎显示名（便于主菜单和 JVM 单测）。 */
    fun engineDisplayName(gameId: String, defaultName: String, isX86: Boolean): String =
        if (isX86 && gameId in X86_FAIRY_GAME_IDS) FAIRY_ENGINE_NAME else defaultName

    fun engineDisplayName(gameId: String, defaultName: String): String =
        engineDisplayName(gameId, defaultName, isX86())

    /**
     * USI 引擎启动选项：
     * - YaneuraOu：传 EvalDir，并使用专用 USI_OwnBook / MinimumThinkingTime / RoundUpToFullSecond；
     * - Fairy-Stockfish：不传 EvalDir，改传 EvalFile，且不发送 YaneuraOu 专属选项。
     */
    fun usiStartupOptions(evalDirPath: String?, evalFilePath: String?): List<String> = buildList {
        if (evalDirPath != null) add("setoption name EvalDir value $evalDirPath")
        add("setoption name USI_Hash value 256")
        if (evalFilePath != null) {
            add("setoption name EvalFile value $evalFilePath")
        } else {
            add("setoption name USI_OwnBook value false")
            add("setoption name MinimumThinkingTime value 1")
            add("setoption name RoundUpToFullSecond value false")
        }
    }

    /** 仅依据 ABI 字符串判断（便于 JVM 单测）。 */
    fun isX86Abi(abi: String?): Boolean {
        val normalized = abi?.trim()?.lowercase() ?: return false
        return normalized == "x86" || normalized == "x86_64" || normalized.startsWith("x86-")
    }

    /** 当前设备首选 ABI 是否为 x86/x86_64。 */
    fun isX86(): Boolean {
        val primary = Build.SUPPORTED_ABIS?.firstOrNull() ?: return false
        return isX86Abi(primary)
    }
}