package com.example.xiangqi.online

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineVersionPolicyTest {

    @Test
    fun releaseAndReleaseWithSameVersionAreCompatible() {
        val local = OnlineAppInfo("1.3.0", debuggable = false)
        val remote = OnlinePeerInfo("1.3.0", debuggable = false)
        assertTrue(OnlineVersionPolicy.isCompatible(local, remote))
    }

    @Test
    fun releaseAndReleaseWithDifferentVersionsAreRejected() {
        val local = OnlineAppInfo("1.4.0", debuggable = false)
        val remote = OnlinePeerInfo("1.3.0", debuggable = false)
        assertFalse(OnlineVersionPolicy.isCompatible(local, remote))
    }

    @Test
    fun debugCanConnectToReleaseWithDifferentVersion() {
        val debug = OnlineAppInfo("1.0", debuggable = true)
        val release = OnlinePeerInfo("1.3", debuggable = false)
        assertTrue(OnlineVersionPolicy.isCompatible(debug, release))
        assertTrue(
            OnlineVersionPolicy.isCompatible(
                OnlineAppInfo("1.3", debuggable = false),
                OnlinePeerInfo("1.0", debuggable = true)
            )
        )
    }

    @Test
    fun debugCanConnectToAnyDebugVersion() {
        val local = OnlineAppInfo("1.0", debuggable = true)
        val remote = OnlinePeerInfo("9.9", debuggable = true)
        assertTrue(OnlineVersionPolicy.isCompatible(local, remote))
    }

    @Test
    fun releaseRejectsLegacyPeerWithoutVersionFields() {
        val release = OnlineAppInfo("1.3.2", debuggable = false)
        assertFalse(OnlineVersionPolicy.isCompatible(release, null))
    }

    @Test
    fun debugAllowsLegacyPeerWithoutVersionFields() {
        val debug = OnlineAppInfo("1.0", debuggable = true)
        assertTrue(OnlineVersionPolicy.isCompatible(debug, null))
    }

    @Test
    fun releaseAllowsDebugPeerWithFixedOneZeroVersion() {
        val release = OnlineAppInfo("1.3.2", debuggable = false)
        val debug = OnlinePeerInfo("1.0", debuggable = true)
        assertTrue(OnlineVersionPolicy.isCompatible(release, debug))
    }

    @Test
    fun releaseRejectsBlankPeerVersion() {
        val release = OnlineAppInfo("1.3.2", debuggable = false)
        assertFalse(OnlineVersionPolicy.isCompatible(release, OnlinePeerInfo(" ", debuggable = false)))
    }

    @Test
    fun legacyMismatchMessageExplainsOldClient() {
        val release = OnlineAppInfo("1.3.2", debuggable = false)
        val message = OnlineVersionPolicy.mismatchMessage(release, null)
        assertTrue(message.contains("正式版"))
        assertTrue(message.contains("旧版客户端"))
    }

    @Test
    fun mismatchMessageContainsBothVersions() {
        val local = OnlineAppInfo("1.4.0", debuggable = false)
        val remote = OnlinePeerInfo("1.3.0", debuggable = false)
        val message = OnlineVersionPolicy.mismatchMessage(local, remote)
        assertTrue(message.contains("1.4.0"))
        assertTrue(message.contains("1.3.0"))
    }
}