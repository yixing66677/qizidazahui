package com.example.xiangqi.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineRuntimeTest {

    @Test
    fun detectsX86Abis() {
        assertTrue(EngineRuntime.isX86Abi("x86_64"))
        assertTrue(EngineRuntime.isX86Abi("x86"))
        assertTrue(EngineRuntime.isX86Abi("X86_64"))
        assertTrue(EngineRuntime.isX86Abi("x86-64"))
    }

    @Test
    fun rejectsNonX86Abis() {
        assertFalse(EngineRuntime.isX86Abi("arm64-v8a"))
        assertFalse(EngineRuntime.isX86Abi("armeabi-v7a"))
        assertFalse(EngineRuntime.isX86Abi(""))
        assertFalse(EngineRuntime.isX86Abi(null))
    }

    @Test
    fun engineDisplayNameSwitchesOnlyTheThreeX86FairyGames() {
        assertEquals("Fairy-Stockfish", EngineRuntime.engineDisplayName("xiangqi", "Pikafish", true))
        assertEquals("Fairy-Stockfish", EngineRuntime.engineDisplayName("chess", "Stockfish", true))
        assertEquals("Fairy-Stockfish", EngineRuntime.engineDisplayName("shogi", "YaneuraOu", true))
        assertEquals("KataGo", EngineRuntime.engineDisplayName("go", "KataGo", true))
        assertEquals("Pikafish", EngineRuntime.engineDisplayName("xiangqi", "Pikafish", false))
        assertEquals("Stockfish", EngineRuntime.engineDisplayName("chess", "Stockfish", false))
        assertEquals("YaneuraOu", EngineRuntime.engineDisplayName("shogi", "YaneuraOu", false))
    }

    @Test
    fun usiStartupOptionsKeepYaneuraOuAndUseEvalFileForFairy() {
        assertEquals(
            listOf(
                "setoption name EvalDir value /work/eval",
                "setoption name USI_Hash value 256",
                "setoption name USI_OwnBook value false",
                "setoption name MinimumThinkingTime value 1",
                "setoption name RoundUpToFullSecond value false"
            ),
            EngineRuntime.usiStartupOptions("/work/eval", null)
        )
        assertEquals(
            listOf(
                "setoption name USI_Hash value 256",
                "setoption name EvalFile value /work/shogi-9ab5e57f31d0.nnue"
            ),
            EngineRuntime.usiStartupOptions(null, "/work/shogi-9ab5e57f31d0.nnue")
        )
    }

    @Test
    fun shogiConstantsMatchBundledAsset() {
        assertEquals("shogi-9ab5e57f31d0.nnue", EngineRuntime.SHOGI_NNUE_ASSET)
        assertEquals("shogi_fairy_x86", EngineRuntime.SHOGI_X86_FAIRY_DIR)
    }
}