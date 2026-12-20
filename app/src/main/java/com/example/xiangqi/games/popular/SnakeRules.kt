package com.example.xiangqi.games.popular

/** 贪吃蛇纯规则工具（与 Android View 解耦，便于 JVM 单测）。 */
object SnakeRules {
    /**
     * 转向是否与当前实际行进方向相反。
     * 必须比较当前方向而不是尚未执行的下一方向：否则“向右时在一个 tick 内先按上再按左”
     * 会把最终方向改成向左，下一 tick 直接撞进自己的脖子。
     */
    fun isOpposite(curDx: Int, curDy: Int, newDx: Int, newDy: Int): Boolean =
        curDx + newDx == 0 && curDy + newDy == 0 && (curDx != 0 || curDy != 0)
}