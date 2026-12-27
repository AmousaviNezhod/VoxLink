package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.VoxlinkStore
import com.example.model.AudioOutputRoute
import com.example.model.AudioQuality
import com.example.model.VoiceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Persistence tests: persistent device identity + the host-global ban list.
 * Robolectric provides a real SharedPreferences-backed Context.
 */
@RunWith(RobolectricTestRunner::class)
class VoxlinkStoreTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun deviceIdIsStableAcrossCalls() {
        val first = VoxlinkStore.deviceId(context)
        val second = VoxlinkStore.deviceId(context)
        assertEquals(first, second)
        assertTrue(first.isNotBlank())
    }

    @Test
    fun deviceIdIsNotIpDerived() {
        // Identity must be a random UUID, not tied to any network address.
        val id = VoxlinkStore.deviceId(context)
        assertFalse(id.contains("."))
        assertFalse(id.contains(":"))
        assertEquals(36, id.length)  // standard UUID with dashes
    }

    @Test
    fun banListAddAndRemoveRoundTrip() {
        val afterAdd = VoxlinkStore.addToBanList(context, "user-42")
        assertTrue("user-42" in afterAdd)
        // Read-back persists across a fresh call (same prefs file)
        assertTrue("user-42" in VoxlinkStore.banList(context))

        val afterRemove = VoxlinkStore.removeFromBanList(context, "user-42")
        assertFalse("user-42" in afterRemove)
        assertFalse("user-42" in VoxlinkStore.banList(context))
    }

    @Test
    fun banListIsGlobalAcrossRooms() {
        // Spec: the ban list belongs to the host installation, not a room.
        VoxlinkStore.addToBanList(context, "bad-actor")
        // Simulate hosting another room: same store, no room scoping anywhere.
        assertTrue("bad-actor" in VoxlinkStore.banList(context))
        VoxlinkStore.removeFromBanList(context, "bad-actor")
        assertFalse("bad-actor" in VoxlinkStore.banList(context))
    }

    @Test
    fun banAddIsIdempotent() {
        VoxlinkStore.addToBanList(context, "dupe")
        val once = VoxlinkStore.addToBanList(context, "dupe")
        assertEquals(1, once.size)
        VoxlinkStore.removeFromBanList(context, "dupe")
    }

    @Test
    fun voiceModePersistsAndMigratesLegacyBoolean() {
        VoxlinkStore.setVoiceMode(context, VoiceMode.VOICE_ACTIVATED)
        assertEquals(VoiceMode.VOICE_ACTIVATED, VoxlinkStore.voiceMode(context))

        context.getSharedPreferences("voxlink_store", Context.MODE_PRIVATE).edit()
            .putBoolean("voice_mode", true)
            .apply()
        assertEquals(VoiceMode.CONTINUOUS, VoxlinkStore.voiceMode(context))
        assertEquals(VoiceMode.CONTINUOUS.name,
            context.getSharedPreferences("voxlink_store", Context.MODE_PRIVATE)
                .getString("voice_mode", null))
    }

    @Test
    fun audioPipelineSettingsPersist() {
        VoxlinkStore.setAudioQuality(context, AudioQuality.HIGH_QUALITY_48K)
        VoxlinkStore.setOutputRoute(context, AudioOutputRoute.EARPIECE)
        VoxlinkStore.setVoiceProcessingEnabled(context, false)

        assertEquals(AudioQuality.HIGH_QUALITY_48K, VoxlinkStore.audioQuality(context))
        assertEquals(AudioOutputRoute.EARPIECE, VoxlinkStore.outputRoute(context))
        assertFalse(VoxlinkStore.voiceProcessingEnabled(context))
    }

    @Test
    fun userNameDefaultsAndPersists() {
        assertNotEquals("", VoxlinkStore.userName(context))
        VoxlinkStore.setUserName(context, "  VoxMaster  ")
        assertEquals("VoxMaster", VoxlinkStore.userName(context))
    }
}
