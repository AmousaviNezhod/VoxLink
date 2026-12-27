package com.example.model

enum class VoiceMode(val label: String, val description: String) {
    PUSH_TO_TALK("Push-to-Talk", "Transmit audio only while holding the mic button"),
    CONTINUOUS("Continuous Mic", "Microphone stays active until manually muted"),
    VOICE_ACTIVATED("Voice Activated (VAD)", "Automatically transmits when speech is detected")
}

enum class MicState {
    DISABLED,
    READY,
    TRANSMITTING,
    ERROR
}

enum class AudioQuality(val label: String, val sampleRate: Int, val description: String) {
    LOW_LATENCY_16K("Low network use (16 kbps)", 48000, "Speech-optimized bitrate for busy Wi-Fi"),
    HIGH_QUALITY_48K("Clearer voice (32 kbps)", 48000, "Higher bitrate voice; both modes use 48 kHz audio")
}

enum class AudioOutputRoute(val label: String) {
    SPEAKERPHONE("Speakerphone"),
    EARPIECE("Phone Earpiece"),
    BLUETOOTH("Bluetooth / Headset")
}

enum class RoomConnectionState {
    DISCONNECTED,
    DISCOVERING,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}

data class Participant(
    val id: String,
    val name: String,
    val ipAddress: String,
    val isHost: Boolean = false,
    val isLocalUser: Boolean = false,
    val admin: Boolean = false,
    val isSpeaking: Boolean = false,
    val isMuted: Boolean = false,
    val isOnline: Boolean = true,
    val audioLevel: Float = 0f, // 0.0 to 1.0
    val latencyMs: Long = 12L,
    val lastSeenTimestamp: Long = System.currentTimeMillis(),
    val avatarColorHex: Long = 0xFF8B5CF6
)

data class VoiceRoom(
    val roomId: String,
    val roomName: String,
    val hostName: String,
    val hostIp: String,
    val port: Int = 42889,
    val participantCount: Int = 1,
    val maxParticipants: Int = 16,
    val quality: AudioQuality = AudioQuality.LOW_LATENCY_16K,
    val createdAt: Long = System.currentTimeMillis(),
    val pingMs: Long = 8L,
    val roomFull: Boolean = false
)

data class NetworkStatus(
    val isConnected: Boolean = false,
    val isWifi: Boolean = true,
    val localIp: String = "127.0.0.1",
    val networkName: String = "Local network",
    val broadcastIp: String = "255.255.255.255"
)

data class AudioSettings(
    val voiceMode: VoiceMode = VoiceMode.PUSH_TO_TALK,
    val audioQuality: AudioQuality = AudioQuality.LOW_LATENCY_16K,
    val outputRoute: AudioOutputRoute = AudioOutputRoute.SPEAKERPHONE,
    val inputGain: Float = 1.0f, // 0.5 to 2.0
    val noiseGateThreshold: Float = 0.15f, // 0.05 to 0.8
    val voiceProcessingEnabled: Boolean = true,
    val port: Int = 42889
)

