package com.example.xiangqi.games.rubik3d

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** 从本地存档恢复出来的附加进度（几何状态会直接写回 puzzle）。 */
data class Cube3DSavedProgress(
    val history: List<MoveSpec>,
    val userMoveCount: Int
)

/**
 * 3D 魔方进度存档：每块只保存一个累计旋转四元数，恢复时按初始几何一次性重建。
 * 不依赖逐步回放，所以 32×32 也能在打开界面时立即恢复；额外保存操作历史以保留撤销能力。
 */
object Cube3DStateCodec {
    private const val MAGIC = 0x43334431 // "C3D1"
    private const val VERSION = 1
    private const val MAX_HISTORY = 100_000

    fun encode(puzzle: Puzzle3D, history: List<MoveSpec>, userMoveCount: Int): String {
        val pieces = puzzle.pieces
        val historySize = history.size
        val size = 12 + pieces.size * 16 + 4 + historySize * 24 + 4
        val buf = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(MAGIC)
        buf.putInt(VERSION)
        buf.putInt(pieces.size)
        for (p in pieces) {
            val q = p.rotationQuaternion()
            buf.putFloat(q[0]); buf.putFloat(q[1]); buf.putFloat(q[2]); buf.putFloat(q[3])
        }
        buf.putInt(historySize)
        for (m in history) {
            buf.putFloat(m.axis.x); buf.putFloat(m.axis.y); buf.putFloat(m.axis.z)
            buf.putFloat(m.angleDeg)
            buf.putInt(m.mode.ordinal)
            buf.putFloat(m.value)
        }
        buf.putInt(userMoveCount.coerceIn(0, historySize))
        return Base64.getEncoder().encodeToString(buf.array())
    }

    /** 校验并恢复几何。存档损坏、为空或与当前魔方块数不匹配时返回 null，且不改动 puzzle。 */
    fun restore(encoded: String?, puzzle: Puzzle3D): Cube3DSavedProgress? {
        if (encoded.isNullOrBlank()) return null
        return try {
            val bytes = Base64.getDecoder().decode(encoded)
            if (bytes.size < 16) return null
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (buf.int != MAGIC || buf.int != VERSION) return null
            val pieceCount = buf.int
            if (pieceCount != puzzle.pieces.size) return null
            if (bytes.size < 12 + pieceCount * 16 + 4) return null
            val quats = FloatArray(pieceCount * 4)
            for (i in quats.indices) {
                val f = buf.float
                if (!f.isFinite()) return null
                quats[i] = f
            }
            val historySize = buf.int
            if (historySize < 0 || historySize > MAX_HISTORY) return null
            if (buf.remaining() < historySize * 24 + 4) return null
            val modes = SelectMode.values()
            val restoredHistory = ArrayList<MoveSpec>(historySize)
            for (i in 0 until historySize) {
                val ax = buf.float; val ay = buf.float; val az = buf.float
                val angle = buf.float
                val modeOrd = buf.int
                val value = buf.float
                if (!ax.isFinite() || !ay.isFinite() || !az.isFinite() ||
                    !angle.isFinite() || !value.isFinite()
                ) return null
                val axisLen = kotlin.math.sqrt(ax * ax + ay * ay + az * az)
                if (axisLen < 1e-5f) return null
                val mode = modes.getOrNull(modeOrd) ?: return null
                restoredHistory.add(
                    MoveSpec(
                        V3(ax / axisLen, ay / axisLen, az / axisLen),
                        angle, mode, value
                    )
                )
            }
            val savedUserMoves = buf.int
            val userMoves = savedUserMoves.coerceIn(0, historySize)

            for (i in puzzle.pieces.indices) {
                val p = puzzle.pieces[i]
                val qi = i * 4
                p.restoreQuaternion(quats[qi], quats[qi + 1], quats[qi + 2], quats[qi + 3])
            }
            Cube3DSavedProgress(restoredHistory, userMoves)
        } catch (_: Exception) {
            null
        }
    }
}