package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.model.AudioQuality
import com.example.model.AudioSettings
import com.example.model.Participant
import com.example.model.VoiceMode
import com.example.model.VoiceRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read app name string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("VoxLink", appName)
  }

  @Test
  fun `verify default audio settings`() {
    val settings = AudioSettings()
    assertEquals(VoiceMode.PUSH_TO_TALK, settings.voiceMode)
    assertEquals(AudioQuality.LOW_LATENCY_16K, settings.audioQuality)
    assertEquals(42889, settings.port)
    assertTrue(settings.voiceProcessingEnabled)
  }

  @Test
  fun `verify voice room model creation`() {
    val room = VoiceRoom(
      roomId = "VL-1001",
      roomName = "Command Center",
      hostName = "Operator 1",
      hostIp = "192.168.1.50",
      port = 42889
    )
    assertEquals("VL-1001", room.roomId)
    assertEquals("Command Center", room.roomName)
    assertEquals(42889, room.port)
  }

  @Test
  fun `verify participant speaking state toggle`() {
    val participant = Participant(
      id = "p-1",
      name = "Elena",
      ipAddress = "192.168.1.51",
      isSpeaking = false
    )
    assertFalse(participant.isSpeaking)
    val speakingParticipant = participant.copy(isSpeaking = true, audioLevel = 0.75f)
    assertTrue(speakingParticipant.isSpeaking)
    assertEquals(0.75f, speakingParticipant.audioLevel, 0.001f)
  }
}
