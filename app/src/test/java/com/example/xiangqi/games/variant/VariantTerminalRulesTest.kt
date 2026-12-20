package com.example.xiangqi.games.variant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VariantTerminalRulesTest {

    @Test fun koedemEndsWhenEitherCommonerKingIsCaptured() {
        assertNull(VariantTerminalRules.koedemResult("4k3/8/8/8/8/8/8/4K3 w - - 0 1"))
        assertEquals(
            "先手获胜（后手平民王被吃）",
            VariantTerminalRules.koedemResult("4R3/p7/8/8/8/8/8/4K3 b - - 0 1")
        )
        assertEquals(
            "后手获胜（先手平民王被吃）",
            VariantTerminalRules.koedemResult("4k3/8/8/8/8/8/p7/4r3 w - - 0 1")
        )
    }

    @Test fun koedemBoardScanIgnoresPocketAndCastlingFields() {
        // 棋盘上已没有白方 K，仅空格后的易位权字段残留 K，不能当成白王还在
        assertEquals(
            "后手获胜（先手平民王被吃）",
            VariantTerminalRules.koedemResult("4k3/p7/8/8/8/8/8/4R3 w K - 0 1")
        )
        // 白方 K 若只出现在口袋区（[]）里，也不能算棋盘上的平民王
        assertEquals(
            "后手获胜（先手平民王被吃）",
            VariantTerminalRules.koedemResult("4k3/p7/8/8/8/8/8/8[K] w - - 0 1")
        )
        assertNull(VariantTerminalRules.koedemResult("4k3/8/8/8/8/8/8/4K3 w KQ - 0 1"))
    }

    @Test fun antichessTerminalExplainsSelfExtinctionAndNoMoves() {
        // 白方棋子全送光即白胜（无论轮到谁）
        assertEquals(
            "先手获胜（己方棋子已全部送光）",
            VariantTerminalRules.describeTerminal("antichess", "4k3/8/8/8/8/8/8/8 b - - 0 1")
        )
        assertEquals(
            "后手获胜（己方棋子已全部送光）",
            VariantTerminalRules.describeTerminal("antichess", "8/8/8/8/8/8/8/4K3 w - - 0 1")
        )
        // 双方仍有子但轮到的一方无合法着法：无子可动者胜
        assertEquals(
            "先手获胜（轮到走棋但无合法着法）",
            VariantTerminalRules.describeTerminal("antichess", "4k3/8/8/8/8/8/8/K7 w - - 0 1")
        )
        assertEquals(
            "后手获胜（轮到走棋但无合法着法）",
            VariantTerminalRules.describeTerminal("antichess", "k7/8/8/8/8/8/8/4K3 b - - 0 1")
        )
    }

    @Test fun threeCheckTerminalUsesRemainingCheckCounts() {
        assertEquals(
            "先手获胜（累计将军三次）",
            VariantTerminalRules.describeTerminal("threecheck", "4k3/8/8/8/8/8/8/4K2R b K - 0+3 0 1")
        )
        assertEquals(
            "后手获胜（累计将军三次）",
            VariantTerminalRules.describeTerminal("threecheck", "4k3/8/8/8/8/8/8/4K2R w K - 3+0 0 1")
        )
        assertNull(VariantTerminalRules.describeTerminal("threecheck", "4k3/8/8/8/8/8/8/4K2R w - - 3+3 0 1"))
    }

    @Test fun kingOfTheHillTerminalDetectsCenterKing() {
        assertEquals(
            "后手获胜（王进入中心四格）",
            VariantTerminalRules.describeTerminal("kingofthehill", "8/8/8/3k4/8/8/8/4K3 w - - 0 1")
        )
        assertEquals(
            "先手获胜（王进入中心四格）",
            VariantTerminalRules.describeTerminal("kingofthehill", "8/8/8/3K4/8/8/8/4k3 b - - 0 1")
        )
        assertNull(VariantTerminalRules.describeTerminal("kingofthehill", "7k/5Q2/6K1/8/8/8/8/8 b - - 0 1"))
    }

    @Test fun dobutsuTerminalDistinguishesLionCaptureBaselineAndImmobility() {
        assertEquals(
            "后手获胜（白狮被吃）",
            VariantTerminalRules.describeTerminal("dobutsu", "3/3/3/2l[] w - - 0 1")
        )
        assertEquals(
            "先手获胜（黑狮被吃）",
            VariantTerminalRules.describeTerminal("dobutsu", "3/3/3/L2[] b - - 0 1")
        )
        assertEquals(
            "先手获胜（白狮到达底线）",
            VariantTerminalRules.describeTerminal("dobutsu", "L2/3/2l/3[] b - - 0 1")
        )
        assertEquals(
            "后手获胜（黑狮到达底线）",
            VariantTerminalRules.describeTerminal("dobutsu", "3/3/L2/2l[] w - - 0 1")
        )
        // 双方狮子同时都停在对方底线按规则判和
        assertEquals(
            "和棋（双方狮子均到达底线）",
            VariantTerminalRules.describeTerminal("dobutsu", "L2/3/3/2l[] b - - 0 1")
        )
    }

    @Test fun hordeAndShatranjTerminalExplainMaterialWin() {
        assertEquals(
            "后手获胜（白方兵群被吃光）",
            VariantTerminalRules.describeTerminal("horde", "4k3/8/8/8/8/8/8/3q4 b - - 0 1")
        )
        assertNull(VariantTerminalRules.describeTerminal("horde", "4k3/8/8/8/8/8/8/4K3 w - - 0 1"))
        assertEquals(
            "先手获胜（后手只剩单王）",
            VariantTerminalRules.describeTerminal("shatranj", "4k3/8/8/8/8/8/8/R3K3 w - - 0 1")
        )
        assertEquals(
            "后手获胜（先手只剩单王）",
            VariantTerminalRules.describeTerminal("shatranj", "r3k3/8/8/8/8/8/8/4K3 b - - 0 1")
        )
        assertNull(VariantTerminalRules.describeTerminal("shatranj", "4k3/8/8/8/8/8/8/4K3 w - - 0 1"))
    }

    @Test fun courierTerminalExplainsLoneKingAndImmobility() {
        assertEquals(
            "先手获胜（后手只剩单王）",
            VariantTerminalRules.describeTerminal("courier", "4k7/12/12/12/12/12/12/R3K7 w - - 0 1")
        )
        assertEquals(
            "后手获胜（先手只剩单王）",
            VariantTerminalRules.describeTerminal("courier", "r3k7/12/12/12/12/12/12/4K7 w - - 0 1")
        )
        // 双方子力足够时无子可动（将死或困毙）按信使象棋规则判负
        assertEquals(
            "先手获胜（后手将死或困毙）",
            VariantTerminalRules.describeTerminal("courier", "4k6p/12/12/12/12/12/12/R3K1P5 b - - 0 1")
        )
    }

    @Test fun chaturangaAndMinixiangqiTerminalAreLossesForSideToMove() {
        assertEquals(
            "先手获胜（后手将死或困毙）",
            VariantTerminalRules.describeTerminal("chaturanga", "7k/5Pp1/6K1/8/8/8/8/8 b - - 0 1")
        )
        assertEquals(
            "后手获胜（先手将死或困毙）",
            VariantTerminalRules.describeTerminal("minixiangqi", "7/7/7/7/7/1p5/K6 w - - 0 1")
        )
    }

    @Test fun janggiTraditionalBikjangDrawOnlyWhenKingsFace() {
        assertEquals(
            "和棋（将帅照面 bikjang）",
            VariantTerminalRules.describeTerminal("janggitraditional", "4k4/9/9/9/9/9/9/9/9/4K4 b - - 1 1")
        )
        // 中间有子阻挡或不同列都不是照面
        assertNull(
            VariantTerminalRules.describeTerminal("janggitraditional", "4k4/9/9/9/4P4/9/9/9/9/4K4 w - - 0 1")
        )
        assertNull(
            VariantTerminalRules.describeTerminal("janggitraditional", "4k4/9/9/9/9/9/9/9/9/3K5 b - - 0 1")
        )
        // 现代/休闲规则不判照面
        assertNull(
            VariantTerminalRules.describeTerminal("janggimodern", "4k4/9/9/9/9/9/9/9/9/4K4 b - - 1 1")
        )
        assertNull(
            VariantTerminalRules.describeTerminal("janggicasual", "4k4/9/9/9/9/9/9/9/9/4K4 b - - 1 1")
        )
    }

    @Test fun checkCountSummaryAndFiveCheckOrCheckshogiTerminal() {
        assertEquals(
            "还需将军 先2/后3",
            VariantTerminalRules.checkCountSummary("fivecheck", "4k3/8/8/8/8/8/8/4K3 w - - 2+3 0 1")
        )
        assertEquals(
            "还需将军 先1/后1",
            VariantTerminalRules.checkCountSummary("checkshogi", "4k4/9/9/9/9/9/9/9/4K4 w - - 1+1 0 1")
        )
        assertEquals(
            "还需将军 先3/后3",
            VariantTerminalRules.checkCountSummary("threecheck", "4k3/8/8/8/8/8/8/4K3 w - - 3+3 0 1")
        )
        assertNull(VariantTerminalRules.checkCountSummary("chess", "4k3/8/8/8/8/8/8/4K3 w - - 3+3 0 1"))
        assertEquals(
            "先手获胜（累计将军五次）",
            VariantTerminalRules.describeTerminal("fivecheck", "4k3/8/8/8/8/8/8/4K3 b - - 0+5 0 1")
        )
        assertEquals(
            "后手获胜（累计将军五次）",
            VariantTerminalRules.describeTerminal("fivecheck", "4k3/8/8/8/8/8/8/4K3 w - - 5+0 0 1")
        )
        assertNull(
            VariantTerminalRules.describeTerminal("fivecheck", "4k3/8/8/8/8/8/8/4K3 w - - 5+5 0 1")
        )
        assertEquals(
            "先手获胜（首次将军成功）",
            VariantTerminalRules.describeTerminal("checkshogi", "4k4/9/9/9/9/9/9/9/4K4 b - - 0+1 0 1")
        )
        assertEquals(
            "后手获胜（首次将军成功）",
            VariantTerminalRules.describeTerminal("checkshogi", "4k4/9/9/9/9/9/9/9/4K4 w - - 1+0 0 1")
        )
    }

    @Test fun clobberBreakthroughJesonmorAndAtaxxTerminal() {
        assertEquals(
            "后手获胜（先手无子可吃）",
            VariantTerminalRules.describeTerminal("clobber", "k4/5/5/5/5/K4 w - - 0 1")
        )
        assertEquals(
            "先手获胜（后手无子可吃）",
            VariantTerminalRules.describeTerminal("clobber", "k4/5/5/5/5/K4 b - - 0 1")
        )
        assertEquals(
            "后手获胜（先手无子可吃）",
            VariantTerminalRules.describeTerminal("clobber10", "k4/5/5/5/5/5/5/5/5/K4 w - - 0 1")
        )
        assertEquals(
            "先手获胜（后手无子可吃）",
            VariantTerminalRules.describeTerminal("clobber10", "k4/5/5/5/5/5/5/5/5/K4 b - - 0 1")
        )
        assertEquals(
            "先手获胜（白兵到达底线）",
            VariantTerminalRules.describeTerminal("breakthrough", "P7/8/8/8/8/8/8/4K2k b - - 0 1")
        )
        assertEquals(
            "后手获胜（黑兵到达底线）",
            VariantTerminalRules.describeTerminal("breakthrough", "4K2k/8/8/8/8/8/8/p7 w - - 0 1")
        )
        assertEquals(
            "后手获胜（先手无子可动）",
            VariantTerminalRules.describeTerminal("breakthrough", "7k/8/8/8/8/8/8/K7 w - - 0 1")
        )
        assertEquals(
            "先手获胜（占据中心 e5）",
            VariantTerminalRules.describeTerminal("jesonmor", "4k4/9/9/9/4N4/9/9/9/4K4 w - - 0 1")
        )
        assertEquals(
            "后手获胜（占据中心 e5）",
            VariantTerminalRules.describeTerminal("jesonmor", "4k4/9/9/9/4n4/9/9/9/4K4 b - - 0 1")
        )
        assertEquals(
            "后手获胜（先手无子可动）",
            VariantTerminalRules.describeTerminal("jesonmor", "4k4/9/9/9/9/9/9/9/4K4 w - - 0 1")
        )
        assertEquals(
            "和棋（双方占地相同）",
            VariantTerminalRules.describeTerminal("ataxx", "4P2/7/7/7/7/7/p6 w - - 0 1")
        )
        assertEquals(
            "先手获胜（占地较多）",
            VariantTerminalRules.describeTerminal("ataxx", "4P2/7/7/7/7/7/7 b - - 0 1")
        )
        assertEquals(
            "后手获胜（占地较多）",
            VariantTerminalRules.describeTerminal("ataxx", "7/7/7/7/7/7/p6 w - - 0 1")
        )
        assertEquals(
            "先手获胜（后手将死或困毙）",
            VariantTerminalRules.describeTerminal("supply", "4k4/9/9/9/9/9/9/9/9/4K4 b - - 0 1")
        )
    }

    @Test fun extinctionAtomarAndArmageddonTerminal() {
        assertEquals(
            "后手获胜（先手有兵种被吃光）",
            VariantTerminalRules.describeTerminal("extinction", "kqrbnp2/8/8/8/8/8/8/RBNKP3 w - - 0 1")
        )
        assertEquals(
            "先手获胜（后手有兵种被吃光）",
            VariantTerminalRules.describeTerminal("extinction", "krbnp3/8/8/8/8/8/8/QRBNKP2 b - - 0 1")
        )
        assertEquals(
            "先手获胜（后手王被消灭）",
            VariantTerminalRules.describeTerminal("atomar", "8/8/8/8/8/8/8/4K3 b - - 0 1")
        )
        assertEquals(
            "后手获胜（先手王被消灭）",
            VariantTerminalRules.describeTerminal("atomar", "4k3/8/8/8/8/8/8/8 w - - 0 1")
        )
        assertEquals(
            "先手获胜（将死）",
            VariantTerminalRules.describeTerminal("armageddon", "7k/6Q1/5K2/8/8/8/8/8 b - - 0 1", inCheck = true)
        )
        assertEquals(
            "后手获胜（将死）",
            VariantTerminalRules.describeTerminal("armageddon", "7k/8/5KQ1/8/8/8/8/8 w - - 0 1", inCheck = true)
        )
        assertEquals(
            "后手获胜（困毙按和棋计，黑方和棋胜）",
            VariantTerminalRules.describeTerminal("armageddon", "7k/8/5KQ1/8/8/8/8/8 b - - 0 1", inCheck = false)
        )
        assertEquals(
            "后手获胜（困毙按和棋计，黑方和棋胜）",
            VariantTerminalRules.describeTerminal("armageddon", "7k/8/5KQ1/8/8/8/8/8 w - - 0 1", inCheck = false)
        )
        assertEquals(
            "后手获胜（将死或困毙）",
            VariantTerminalRules.describeTerminal("armageddon", "7k/8/5KQ1/8/8/8/8/8 w - - 0 1")
        )
        assertNull(
            VariantTerminalRules.describeTerminal("armageddon", "7k/8/5KQ1/8/8/8/8/8 b - - 0 1")
        )
    }

    @Test fun giveawayTerminalMatchesAntichessWithCastling() {
        assertEquals(
            "先手获胜（己方棋子已全部送光）",
            VariantTerminalRules.describeTerminal("giveaway", "4k3/8/8/8/8/8/8/8 b - - 0 1")
        )
        assertEquals(
            "后手获胜（己方棋子已全部送光）",
            VariantTerminalRules.describeTerminal("giveaway", "8/8/8/8/8/8/8/4K3 w - - 0 1")
        )
        assertEquals(
            "先手获胜（轮到走棋但无合法着法）",
            VariantTerminalRules.describeTerminal("giveaway", "4k3/8/8/8/8/8/8/K7 w - - 0 1")
        )
        assertEquals(
            "后手获胜（轮到走棋但无合法着法）",
            VariantTerminalRules.describeTerminal("giveaway", "k7/8/8/8/8/8/8/4K3 b - - 0 1")
        )
    }

    @Test fun isolationAndJoustTerminalAreNoMoveLosses() {
        assertEquals(
            "后手获胜（先手无路可走）",
            VariantTerminalRules.describeTerminal("isolation", "3p2/6/6/6/6/6/6/2P3 w - - 0 1")
        )
        assertEquals(
            "先手获胜（后手无路可走）",
            VariantTerminalRules.describeTerminal("joust", "8/8/8/4n3/3N4/8/8/8 b - - 0 1")
        )
    }

    @Test fun kingletTerminalExplainsPawnExtinction() {
        assertEquals(
            "后手获胜（先手兵尽）",
            VariantTerminalRules.describeTerminal("kinglet", "4k3/8/8/8/8/8/p7/4K3 w - - 0 1")
        )
        assertEquals(
            "先手获胜（后手兵尽）",
            VariantTerminalRules.describeTerminal("kinglet", "4k3/P7/8/8/8/8/8/4K3 b - - 0 1")
        )
        // 双方兵同时为 0 时按引擎检查顺序判行棋方胜
        assertEquals(
            "先手获胜（双方兵尽，行棋方胜）",
            VariantTerminalRules.describeTerminal("kinglet", "4k3/8/8/8/8/8/8/4K3 w - - 0 1")
        )
        assertEquals(
            "后手获胜（双方兵尽，行棋方胜）",
            VariantTerminalRules.describeTerminal("kinglet", "4k3/8/8/8/8/8/8/4K3 b - - 0 1")
        )
    }

    @Test fun losersTerminalUsesReversedRulesAndPieceThreshold() {
        // 双方均多于 1 子且黑王被将死：被将死方（黑）获胜
        assertEquals(
            "后手获胜（后手无合法着法，按败者规则获胜）",
            VariantTerminalRules.describeTerminal("losers", "7k/6Q1/5K2/8/8/8/8/6p1 b - - 0 1")
        )
        // 任意一方棋子总数 ≤1 时该方立即获胜
        assertEquals(
            "先手获胜（先手棋子仅剩 1 枚及以下，立即获胜）",
            VariantTerminalRules.describeTerminal("losers", "4k3/8/8/8/8/8/p7/4K3 w - - 0 1")
        )
        assertEquals(
            "后手获胜（后手棋子仅剩 1 枚及以下，立即获胜）",
            VariantTerminalRules.describeTerminal("losers", "4k3/P7/8/8/8/8/8/4K3 b - - 0 1")
        )
        // 双方同时 ≤1 子时按引擎先检查对手的顺序判行棋方对手胜
        assertEquals(
            "后手获胜（双方均只剩 1 子及以下，行棋方对手胜）",
            VariantTerminalRules.describeTerminal("losers", "4k3/8/8/8/8/8/8/4K3 w - - 0 1")
        )
        assertEquals(
            "先手获胜（双方均只剩 1 子及以下，行棋方对手胜）",
            VariantTerminalRules.describeTerminal("losers", "4k3/8/8/8/8/8/8/4K3 b - - 0 1")
        )
    }

    @Test fun misereTerminalDistinguishesCheckmateAndStalemate() {
        assertEquals(
            "后手获胜（被将死方获胜）",
            VariantTerminalRules.describeTerminal("misere", "7k/6Q1/5K2/8/8/8/8/8 b - - 0 1", inCheck = true)
        )
        assertEquals(
            "先手获胜（被将死方获胜）",
            VariantTerminalRules.describeTerminal("misere", "7k/6Q1/5K2/8/8/8/8/8 w - - 0 1", inCheck = true)
        )
        assertEquals(
            "和棋（困毙）",
            VariantTerminalRules.describeTerminal("misere", "7k/8/5KQ1/8/8/8/8/8 b - - 0 1", inCheck = false)
        )
        assertNull(VariantTerminalRules.describeTerminal("misere", "7k/8/5KQ1/8/8/8/8/8 b - - 0 1"))
    }

    @Test fun shogiFamilyTerminalIsLossForSideToMove() {
        assertEquals(
            "后手获胜（先手将死或无子可动）",
            VariantTerminalRules.describeTerminal("micro", "k3/4/4/4/K3 w - - 0 1")
        )
        assertEquals(
            "先手获胜（后手将死或无子可动）",
            VariantTerminalRules.describeTerminal("micro", "k3/4/4/4/K3 b - - 0 1")
        )
        assertEquals(
            "先手获胜（后手将死或无子可动）",
            VariantTerminalRules.describeTerminal("shogi_variant", "k8/9/9/9/9/9/9/9/K8 b 0 1")
        )
        assertEquals(
            "后手获胜（先手王室子被将死或无子可动）",
            VariantTerminalRules.describeTerminal("shoshogi", "k8/9/9/9/9/9/9/9/K8 w 0 1")
        )
    }

    @Test fun suicideTerminalUsesPieceCountOnStalemate() {
        // 送光己方棋子：白方 0 子先手胜、黑方 0 子后手胜
        assertEquals(
            "先手获胜（己方棋子已全部送光）",
            VariantTerminalRules.describeTerminal("suicide", "4k3/8/8/8/8/8/8/8 b - - 0 1")
        )
        assertEquals(
            "后手获胜（己方棋子已全部送光）",
            VariantTerminalRules.describeTerminal("suicide", "8/8/8/8/8/8/8/4K3 w - - 0 1")
        )
        // 困毙时行棋方子少胜、子多负、相同和棋
        assertEquals(
            "先手获胜（困毙且先手棋子较少）",
            VariantTerminalRules.describeTerminal("suicide", "4k3/8/8/8/8/8/p7/4K3 w - - 0 1")
        )
        assertEquals(
            "先手获胜（困毙且后手棋子较多）",
            VariantTerminalRules.describeTerminal("suicide", "4k3/8/8/8/8/8/p7/4K3 b - - 0 1")
        )
        assertEquals(
            "和棋（困毙且双方子数相同）",
            VariantTerminalRules.describeTerminal("suicide", "4k3/8/8/8/8/8/8/4K3 w - - 0 1")
        )
    }

    @Test fun threeKingsTerminalTriggersWhenAnyKingIsCaptured() {
        assertEquals(
            "先手获胜（后手王剩 2 枚及以下）",
            VariantTerminalRules.describeTerminal("threekings", "kk6/8/8/8/8/8/8/KKK5 w - - 0 0")
        )
        assertEquals(
            "后手获胜（先手王剩 2 枚及以下）",
            VariantTerminalRules.describeTerminal("threekings", "kkk5/8/8/8/8/8/8/KK6 b - - 0 0")
        )
        // 双方同时剩 2 王及以下时按引擎先检查对手的顺序判行棋方对手胜
        assertEquals(
            "先手获胜（双方王均剩 2 枚及以下，行棋方对手先触发灭绝）",
            VariantTerminalRules.describeTerminal("threekings", "kk6/8/8/8/8/8/8/KK6 w - - 0 0")
        )
        assertEquals(
            "后手获胜（双方王均剩 2 枚及以下，行棋方对手先触发灭绝）",
            VariantTerminalRules.describeTerminal("threekings", "kk6/8/8/8/8/8/8/KK6 b - - 0 0")
        )
        // 双方都还有 3 王且无着法时为普通困毙和棋
        assertEquals(
            "和棋（困毙）",
            VariantTerminalRules.describeTerminal("threekings", "kkk5/8/8/8/8/8/8/KKK5 w - - 0 0")
        )
    }

    @Test fun codrusTerminalRewardsLosingKingAndStalemateWin() {
        assertEquals(
            "先手获胜（先手王被吃反而获胜）",
            VariantTerminalRules.describeTerminal("codrus", "4k3/8/8/8/8/8/8/8 b - - 0 1")
        )
        assertEquals(
            "后手获胜（后手王被吃反而获胜）",
            VariantTerminalRules.describeTerminal("codrus", "8/8/8/8/8/8/8/4K3 w - - 0 1")
        )
        assertEquals(
            "后手获胜（双方王均被吃，行棋方对手胜）",
            VariantTerminalRules.describeTerminal("codrus", "8/8/8/8/8/8/8/8 w - - 0 1")
        )
        assertEquals(
            "先手获胜（双方王均被吃，行棋方对手胜）",
            VariantTerminalRules.describeTerminal("codrus", "8/8/8/8/8/8/8/8 b - - 0 1")
        )
        assertEquals(
            "先手获胜（轮到走棋但无合法着法）",
            VariantTerminalRules.describeTerminal("codrus", "4k3/8/8/8/8/8/8/4K3 w KQkq - 0 1")
        )
    }

    @Test fun flipelloFamilyTerminalCountsBoardPiecesOnly() {
        for (id in listOf("flipello", "flipello10", "flipersi")) {
            assertEquals(
                "先手获胜（盘面棋子较多）",
                VariantTerminalRules.describeTerminal(id, "PP6/p7/8/8/8/8/8/8 w - - 0 1")
            )
            assertEquals(
                "后手获胜（盘面棋子较多）",
                VariantTerminalRules.describeTerminal(id, "P7/pp6/8/8/8/8/8/8 b - - 0 1")
            )
            assertEquals(
                "和棋（盘面棋子数相同）",
                VariantTerminalRules.describeTerminal(id, "P7/p7/8/8/8/8/8/8 w - - 0 1")
            )
        }
    }

    @Test fun foxHoundsTerminalChecksLastRankAndStuckSide() {
        assertEquals(
            "先手获胜（狐狸到达底线）",
            VariantTerminalRules.describeTerminal("foxhounds", "7F/8/8/8/8/8/8/8 b - - 0 1")
        )
        assertEquals(
            "先手获胜（狐狸到达底线）",
            VariantTerminalRules.describeTerminal("fox-and-hounds", "7F/8/8/8/8/8/8/8 b - - 0 1")
        )
        assertEquals(
            "后手获胜（狐狸被猎犬困住）",
            VariantTerminalRules.describeTerminal("foxhounds", "8/8/8/8/4F3/8/8/h1h1h1h1 w - - 0 1")
        )
        assertEquals(
            "先手获胜（猎犬无路可走）",
            VariantTerminalRules.describeTerminal("foxhounds", "8/8/8/8/4F3/8/8/h1h1h1h1 b - - 0 1")
        )
    }

    @Test fun isolation7x7AndJudkinsTerminalAreLossesForSideToMove() {
        assertEquals(
            "后手获胜（先手无路可走）",
            VariantTerminalRules.describeTerminal("isolation7x7", "3p3/7/7/7/7/**5/P*5 w - - 0 1")
        )
        assertEquals(
            "先手获胜（后手无路可走）",
            VariantTerminalRules.describeTerminal("isolation7x7", "3p3/7/7/7/7/**5/P*5 b - - 0 1")
        )
        assertEquals(
            "后手获胜（先手将死或无子可动）",
            VariantTerminalRules.describeTerminal("judkins", "k5/6/6/6/6/K5 w - - 0 1")
        )
        assertEquals(
            "先手获胜（后手将死或无子可动）",
            VariantTerminalRules.describeTerminal("judkins", "k5/6/6/6/6/K5 b - - 0 1")
        )
    }

    @Test fun karoukTerminalAndSummaryUseFirstCheckWin() {
        val start = "rnsmksnr/8/pppppppp/8/8/PPPPPPPP/8/RNSKMSNR w DEde - 1+1 0 1"
        assertEquals("首次将军即胜 先1/后1", VariantTerminalRules.checkCountSummary("karouk", start))
        assertEquals(
            "先手获胜（首次将军成功）",
            VariantTerminalRules.describeTerminal("karouk", "4k2R/8/8/8/8/8/8/K7 b - 30 0+1 6 1")
        )
        assertEquals(
            "后手获胜（首次将军成功）",
            VariantTerminalRules.describeTerminal("karouk", "k7/8/8/8/8/8/8/4K2r w - 30 1+0 6 1")
        )
    }

    @Test fun spartanAndCoregalUseEngineScoreForCheckmateVsStalemate() {
        assertEquals(
            "和棋（困毙）",
            VariantTerminalRules.describeTerminal(
                "spartan", "k7/2K5/1Q6/8/8/8/8/8 b - - 0 1", inCheck = false, score = "cp 0 nodes 1"
            )
        )
        assertEquals(
            "先手获胜（后手被将死）",
            VariantTerminalRules.describeTerminal(
                "spartan", "k7/1QK5/8/8/8/8/8/8 b - - 0 1", inCheck = false, score = "mate 0 nodes 1"
            )
        )
        assertEquals(
            "后手获胜（先手被将死）",
            VariantTerminalRules.describeTerminal(
                "spartan", "k7/1QK5/8/8/8/8/8/8 w - - 0 1", inCheck = false, score = "mate 0 nodes 1"
            )
        )
        assertEquals(
            "和棋（困毙）",
            VariantTerminalRules.describeTerminal(
                "coregal", "k7/2K5/1Q6/8/8/8/8/8 b - - 0 1", inCheck = false, score = "cp 0 nodes 1"
            )
        )
        assertEquals(
            "先手获胜（后手王/后被将死）",
            VariantTerminalRules.describeTerminal(
                "coregal", "k7/1QK5/8/8/8/8/8/8 b - - 0 1", inCheck = false, score = "mate 0 nodes 1"
            )
        )
        assertNull(
            VariantTerminalRules.describeTerminal("coregal", "k7/2K5/1Q6/8/8/8/8/8 b - - 0 1")
        )
    }

    @Test fun petrifiedAndImmediateResultUseCommonerKingPresence() {
        assertNull(VariantTerminalRules.petrifiedResult("4k3/8/8/8/8/8/8/4K3 w - - 0 1"))
        assertEquals(
            "先手获胜（后手王被吃并石化）",
            VariantTerminalRules.petrifiedResult("4R3/8/8/8/8/8/8/4K3 b - - 0 1")
        )
        assertEquals(
            "后手获胜（先手王被吃并石化）",
            VariantTerminalRules.petrifiedResult("4k3/8/8/8/8/8/8/4r3 w - - 0 1")
        )
        assertEquals(
            "和棋（双方王均已被石化）",
            VariantTerminalRules.petrifiedResult("8/8/8/8/8/8/8/8 w - - 0 1")
        )
        // 棋盘外字段（易位权/口袋）里残留 K 不能当成王还在
        assertEquals(
            "先手获胜（后手王被吃并石化）",
            VariantTerminalRules.petrifiedResult("8/8/8/8/8/8/8/4K3 b K - 0 1")
        )
        assertEquals(
            "先手获胜（后手王被吃并石化）",
            VariantTerminalRules.immediateResult("petrified", "8/8/8/8/8/8/8/4K3 b - - 0 1")
        )
        assertNull(VariantTerminalRules.immediateResult("petrified", "4k3/8/8/8/8/8/8/4K3 w - - 0 1"))
    }

    @Test fun petrifiedTerminalUsesEngineScoreForCheckmateVsStalemate() {
        assertEquals(
            "先手获胜（后手被将死）",
            VariantTerminalRules.describeTerminal(
                "petrified", "7k/6Q1/6K1/8/8/8/8/8 b - - 0 1", score = "mate 0 nodes 1"
            )
        )
        assertEquals(
            "后手获胜（先手被将死）",
            VariantTerminalRules.describeTerminal(
                "petrified", "8/8/8/8/8/6k1/6q1/7K w - - 0 1", score = "mate 0 nodes 1"
            )
        )
        assertEquals(
            "和棋（困毙）",
            VariantTerminalRules.describeTerminal(
                "petrified", "7k/5Q2/6K1/8/8/8/8/8 b - - 0 1", score = "cp 0 nodes 1"
            )
        )
        assertNull(VariantTerminalRules.describeTerminal("petrified", "7k/5Q2/6K1/8/8/8/8/8 b - - 0 1"))
    }

    @Test fun nocheckAtomicTerminalCoversOneOrBothKingsMissing() {
        assertEquals(
            "先手获胜（后手王被消灭）",
            VariantTerminalRules.describeTerminal("nocheckatomic", "8/8/8/8/8/8/8/4K3 b - - 0 1")
        )
        assertEquals(
            "后手获胜（先手王被消灭）",
            VariantTerminalRules.describeTerminal("nocheckatomic", "4k3/8/8/8/8/8/8/8 w - - 0 1")
        )
        // 双方王同时被炸掉：引擎按先检查行棋方对手的灭绝顺序结算，行棋方胜（刚走棋方负）
        assertEquals(
            "先手获胜（双方王同时被炸掉，轮到走棋方胜）",
            VariantTerminalRules.describeTerminal("nocheckatomic", "8/8/8/8/8/8/8/8 w - - 0 1")
        )
        assertEquals(
            "后手获胜（双方王同时被炸掉，轮到走棋方胜）",
            VariantTerminalRules.describeTerminal("nocheckatomic", "8/8/8/8/8/8/8/8 b - - 0 1")
        )
        assertEquals(
            "和棋（无合法着法）",
            VariantTerminalRules.describeTerminal("nocheckatomic", "4k3/8/8/8/8/8/8/4K3 w - - 0 1")
        )
    }

    @Test fun duckTerminalCoversKingCaptureAndStalemateWin() {
        assertEquals(
            "先手获胜（后手王被吃）",
            VariantTerminalRules.describeTerminal("duck", "8/8/8/8/8/8/8/4K3 b - - 0 1")
        )
        assertEquals(
            "后手获胜（先手王被吃）",
            VariantTerminalRules.describeTerminal("duck", "4k3/8/8/8/8/8/8/8 w - - 0 1")
        )
        // 双方王都在但无合法着法：duck 的 stalemateValue=+MATE，行棋方反而获胜
        assertEquals(
            "先手获胜（困毙无子可动者反而获胜）",
            VariantTerminalRules.describeTerminal("duck", "4k3/8/8/8/8/8/8/4K3 w - - 0 1")
        )
        assertEquals(
            "后手获胜（困毙无子可动者反而获胜）",
            VariantTerminalRules.describeTerminal("duck", "4k3/8/8/8/8/8/8/4K3 b - - 0 1")
        )
        assertEquals(
            "先手获胜（双方王均被吃，轮到走棋方胜）",
            VariantTerminalRules.describeTerminal("duck", "8/8/8/8/8/8/8/8 w - - 0 1")
        )
    }

    @Test fun amazonsAndSnailtrailTerminalAreNoMoveLosses() {
        assertEquals(
            "后手获胜（先手亚马逊无路可走）",
            VariantTerminalRules.describeTerminal("amazons", "8/8/8/8/8/8/8/8 w - - 0 1")
        )
        assertEquals(
            "先手获胜（后手亚马逊无路可走）",
            VariantTerminalRules.describeTerminal("amazons", "8/8/8/8/8/8/8/8 b - - 0 1")
        )
        assertEquals(
            "后手获胜（先手蜗牛无路可走）",
            VariantTerminalRules.describeTerminal("snailtrail", "8/8/8/8/8/8/8/8 w - - 0 1")
        )
        assertEquals(
            "先手获胜（后手蜗牛无路可走）",
            VariantTerminalRules.describeTerminal("snailtrail", "8/8/8/8/8/8/8/8 b - - 0 1")
        )
    }

    @Test fun unrelatedVariantFallsBackToNull() {
        assertNull(VariantTerminalRules.describeTerminal("crazyhouse", "4k3/8/8/8/8/8/8/4K3 w - - 0 1"))
        assertNull(VariantTerminalRules.describeTerminal("chess960", "4k3/8/8/8/8/8/8/4K3 w - - 0 1"))
    }
}