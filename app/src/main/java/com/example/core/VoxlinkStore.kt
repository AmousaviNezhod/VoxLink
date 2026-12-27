package com.example.core

import android.content.Context
import android.content.SharedPreferences
import com.example.model.AudioOutputRoute
import com.example.model.AudioQuality
import com.example.model.VoiceMode
import java.util.UUID

/**
 * Persistent identity + host-global ban list.
 *
 * Device identity is a random UUID generated once per installation — never
 * derived from IP/MAC, so DHCP changes and network switches keep identity.
 * The ban list belongs to the HOST INSTALLATION (global across all rooms
 * this device hosts), per spec.
 */
object VoxlinkStore {

    private const val PREFS = "voxlink_store"

    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_USER_NAME = "user_name"
    private const val KEY_BAN_LIST = "ban_list"
    private const val KEY_VOICE_MODE = "voice_mode"
    private const val KEY_AUDIO_QUALITY = "audio_quality"
    private const val KEY_OUTPUT_ROUTE = "output_route"
    private const val KEY_VOICE_PROCESSING = "voice_processing"
    private const val KEY_INPUT_GAIN = "input_gain"
    private const val KEY_NOISE_GATE = "noise_gate"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Stable per-installation identity. */
    fun deviceId(context: Context): String {
        val p = prefs(context)
        val existing = p.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrEmpty()) return existing
        val fresh = UUID.randomUUID().toString()
        p.edit().putString(KEY_DEVICE_ID, fresh).apply()
        return fresh
    }

    fun userName(context: Context): String =
        prefs(context).getString(KEY_USER_NAME, null) ?: "Operator " + (10..99).random()

    fun setUserName(context: Context, name: String) {
        prefs(context).edit().putString(KEY_USER_NAME, name.trim()).apply()
    }

    // ------------------------------------------------------------------
    // Global host ban list (device-wide, all rooms)
    // ------------------------------------------------------------------

    fun banList(context: Context): Set<String> =
        prefs(context).getStringSet(KEY_BAN_LIST, emptySet())?.toSet() ?: emptySet()

    fun addToBanList(context: Context, userId: String): Set<String> {
        val next = banList(context) + userId
        prefs(context).edit().putStringSet(KEY_BAN_LIST, next).apply()
        return next
    }

    fun removeFromBanList(context: Context, userId: String): Set<String> {
        val next = banList(context) - userId
        prefs(context).edit().putStringSet(KEY_BAN_LIST, next).apply()
        return next
    }

    // ------------------------------------------------------------------
    // Audio prefs
    // ------------------------------------------------------------------

    fun voiceMode(context: Context): VoiceMode {
        // Migrate the previous boolean setting without breaking existing installs.
        val p = prefs(context)
        return when (val stored = p.all[KEY_VOICE_MODE]) {
            is String -> VoiceMode.values().firstOrNull { it.name == stored } ?: VoiceMode.PUSH_TO_TALK
            is Boolean -> {
                p.edit().putString(
                    KEY_VOICE_MODE,
                    if (stored) VoiceMode.CONTINUOUS.name else VoiceMode.PUSH_TO_TALK.name
                ).apply()
                if (stored) VoiceMode.CONTINUOUS else VoiceMode.PUSH_TO_TALK
            }
            else -> VoiceMode.PUSH_TO_TALK
        }
    }

    fun setVoiceMode(context: Context, mode: VoiceMode) {
        prefs(context).edit().putString(KEY_VOICE_MODE, mode.name).apply()
    }

    fun audioQuality(context: Context): AudioQuality = enumPreference(
        context, KEY_AUDIO_QUALITY, AudioQuality.LOW_LATENCY_16K
    )

    fun setAudioQuality(context: Context, quality: AudioQuality) {
        prefs(context).edit().putString(KEY_AUDIO_QUALITY, quality.name).apply()
    }

    fun outputRoute(context: Context): AudioOutputRoute = enumPreference(
        context, KEY_OUTPUT_ROUTE, AudioOutputRoute.SPEAKERPHONE
    )

    fun setOutputRoute(context: Context, route: AudioOutputRoute) {
        prefs(context).edit().putString(KEY_OUTPUT_ROUTE, route.name).apply()
    }

    fun voiceProcessingEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_VOICE_PROCESSING, true)

    fun setVoiceProcessingEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VOICE_PROCESSING, enabled).apply()
    }

    private inline fun <reified T : Enum<T>> enumPreference(
        context: Context,
        key: String,
        default: T
    ): T {
        val stored = prefs(context).getString(key, null) ?: return default
        return enumValues<T>().firstOrNull { it.name == stored } ?: default
    }

    fun userNameExists(context: Context): Boolean =
        !prefs(context).getString(KEY_USER_NAME, null).isNullOrBlank()

    fun inputGain(context: Context): Float = prefs(context).getFloat(KEY_INPUT_GAIN, 1.0f)
    fun setInputGain(context: Context, gain: Float) {
        prefs(context).edit().putFloat(KEY_INPUT_GAIN, gain.coerceIn(0.5f, 2.0f)).apply()
    }

    fun noiseGate(context: Context): Float = prefs(context).getFloat(KEY_NOISE_GATE, 0.15f)
    fun setNoiseGate(context: Context, gate: Float) {
        prefs(context).edit().putFloat(KEY_NOISE_GATE, gate.coerceIn(0.05f, 0.60f)).apply()
    }
}
