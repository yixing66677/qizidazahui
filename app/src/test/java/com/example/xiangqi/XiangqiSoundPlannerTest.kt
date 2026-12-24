package com.example.xiangqi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 中国象棋音效编排测试（纯逻辑，不依赖 Android / 音频硬件）。
 */
class XiangqiSoundPlannerTest {

    @Test
    fun normalMove_onlyBoardMove() {
        val cues = XiangqiSoundPlanner.plan(captured = false, inCheck = false, checkmate = false)
        assertEquals(
            listOf(XiangqiSoundCue(XiangqiSoundClip.BOARD_MOVE, 0L)),
            cues
        )
    }

    @Test
    fun capture_playsBoardCaptureThenEatVoice() {
        val cues = XiangqiSoundPlanner.plan(captured = true, inCheck = false, checkmate = false)
        assertEquals(2, cues.size)
        assertEquals(XiangqiSoundClip.BOARD_CAPTURE, cues[0].clip)
        assertEquals(0L, cues[0].delayMs)
        assertEquals(XiangqiSoundClip.VOICE_CAPTURE, cues[1].clip)
        assertEquals(80L, cues[1].delayMs)
    }

    @Test
    fun check_playsBoardMoveThenCheckVoice() {
        val cues = XiangqiSoundPlanner.plan(captured = false, inCheck = true, checkmate = false)
        assertEquals(
            listOf(
                XiangqiSoundCue(XiangqiSoundClip.BOARD_MOVE, 0L),
                XiangqiSoundCue(XiangqiSoundClip.VOICE_CHECK, 80L)
            ),
            cues
        )
    }

    @Test
    fun captureCheck_queuesEatBeforeCheckWithoutOverlap() {
        val cues = XiangqiSoundPlanner.plan(captured = true, inCheck = true, checkmate = false)
        assertEquals(3, cues.size)
        assertEquals(XiangqiSoundClip.BOARD_CAPTURE, cues[0].clip)
        assertEquals(XiangqiSoundClip.VOICE_CAPTURE, cues[1].clip)
        assertEquals(XiangqiSoundClip.VOICE_CHECK, cues[2].clip)
        // “将军”必须等“吃”播完之后再响，不能叠在一起
        assertTrue(cues[2].delayMs >= cues[1].delayMs + XiangqiSoundClip.VOICE_CAPTURE.durationMs)
    }

    @Test
    fun checkmate_usesCheckmateVoiceOnlyInsteadOfCheck() {
        val cues = XiangqiSoundPlanner.plan(captured = false, inCheck = true, checkmate = true)
        assertEquals(2, cues.size)
        assertEquals(XiangqiSoundClip.BOARD_MOVE, cues[0].clip)
        assertEquals(XiangqiSoundClip.VOICE_CHECKMATE, cues[1].clip)
        assertTrue(cues.none { it.clip == XiangqiSoundClip.VOICE_CHECK })
    }

    @Test
    fun captureCheckmate_stillAnnouncesEatThenCheckmate() {
        val cues = XiangqiSoundPlanner.plan(captured = true, inCheck = true, checkmate = true)
        assertEquals(
            listOf(
                XiangqiSoundClip.BOARD_CAPTURE,
                XiangqiSoundClip.VOICE_CAPTURE,
                XiangqiSoundClip.VOICE_CHECKMATE
            ),
            cues.map { it.clip }
        )
        assertTrue(cues[2].delayMs >= cues[1].delayMs + XiangqiSoundClip.VOICE_CAPTURE.durationMs)
    }

    @Test
    fun allClips_mapToDistinctRawResources() {
        val clips = XiangqiSoundClip.values()
        assertEquals(5, clips.size)
        assertEquals(5, clips.map { it.resId }.distinct().size)
        assertEquals(3, clips.count { it.isVoice })
        assertTrue(clips.all { it.durationMs > 0L })
    }
}