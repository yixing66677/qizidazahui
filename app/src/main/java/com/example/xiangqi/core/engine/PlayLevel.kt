package com.example.xiangqi.core.engine

/**
 * 引擎思考级别。
 *  - [Depth]：按搜索深度（go depth N），对应“电脑水平/提示等级”。
 *  - [MoveTime]：按固定思考时间（go movetime ms），用于限时模式。
 */
sealed class PlayLevel {
    data class Depth(val depth: Int) : PlayLevel()
    data class MoveTime(val millis: Long) : PlayLevel()
}
