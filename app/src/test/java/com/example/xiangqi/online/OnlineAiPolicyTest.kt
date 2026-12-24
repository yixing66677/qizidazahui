package com.example.xiangqi.online

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineAiPolicyTest {

    private fun peer(platform: String, on: Boolean) = OnlinePeerAi(platform, on)

    @Test fun x86CanUseArmOnlyWhenBothSwitchesOn() {
        assertTrue(OnlineAiPolicy.canUsePeerAi("x86", true, peer("arm", true)))
        assertFalse(OnlineAiPolicy.canUsePeerAi("x86", false, peer("arm", false)))
        assertFalse(OnlineAiPolicy.canUsePeerAi("x86", false, peer("arm", true)))
        assertFalse(OnlineAiPolicy.canUsePeerAi("x86", true, peer("arm", false)))
    }

    @Test fun bothX86NeverWorksEvenWhenBothSwitchesOn() {
        assertFalse(OnlineAiPolicy.canUsePeerAi("x86", true, peer("x86", true)))
        assertFalse(OnlineAiPolicy.canShareAiWithPeer("x86", true, peer("x86", true)))
    }

    @Test fun bothArmNeverShare() {
        assertFalse(OnlineAiPolicy.canShareAiWithPeer("arm", true, peer("arm", true)))
        assertFalse(OnlineAiPolicy.canUsePeerAi("arm", true, peer("arm", true)))
    }

    @Test fun armSharesWithX86OnlyWhenBothAllow() {
        assertTrue(OnlineAiPolicy.canShareAiWithPeer("arm", true, peer("x86", true)))
        assertFalse(OnlineAiPolicy.canShareAiWithPeer("arm", false, peer("x86", true)))
        assertFalse(OnlineAiPolicy.canShareAiWithPeer("arm", true, peer("x86", false)))
        assertFalse(OnlineAiPolicy.canShareAiWithPeer("arm", true, peer("arm", true)))
    }

    @Test fun legacyUnknownOrMissingPeerFailsClosed() {
        assertFalse(OnlineAiPolicy.canUsePeerAi("x86", true, null))
        assertFalse(OnlineAiPolicy.canShareAiWithPeer("arm", true, null))
        assertFalse(OnlineAiPolicy.canUsePeerAi("x86", true, peer("mips", true)))
        assertFalse(OnlineAiPolicy.canShareAiWithPeer("arm", true, peer("mips", true)))
    }

    @Test fun platformNamesAreNormalized() {
        assertEquals("x86", OnlineAiPolicy.normalizePlatform("x86"))
        assertEquals("x86", OnlineAiPolicy.normalizePlatform("X86_64"))
        assertEquals("arm", OnlineAiPolicy.normalizePlatform("arm64"))
        assertEquals("arm", OnlineAiPolicy.normalizePlatform("arm64-v8a"))
        assertEquals("arm", OnlineAiPolicy.normalizePlatform("aarch64"))
        assertNull(OnlineAiPolicy.normalizePlatform(""))
        assertNull(OnlineAiPolicy.normalizePlatform(null))
    }

    @Test fun normalizedAliasesStillRespectSwitches() {
        assertTrue(OnlineAiPolicy.canUsePeerAi("x86_64", true, peer("arm64-v8a", true)))
        assertTrue(OnlineAiPolicy.canShareAiWithPeer("aarch64", true, peer("x86_64", true)))
    }
}