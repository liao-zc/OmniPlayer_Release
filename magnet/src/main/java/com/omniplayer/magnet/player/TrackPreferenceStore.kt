package com.omniplayer.magnet

import android.content.Context
import androidx.media3.common.Format
import java.security.MessageDigest

/** Per torrent file audio/subtitle choices, stable across player/activity recreation. */
object TrackPreferenceStore {
    data class Preference(val signature: String, val index: Int, val mode: String)

    private const val FILE = "magnet-track-preferences"
    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun key(taskId: String, fileIndex: Int, type: Int): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$taskId:$fileIndex:$type".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "track:$digest"
    }

    fun read(context: Context, taskId: String, fileIndex: Int, type: Int): Preference? {
        val value = prefs(context).getString(key(taskId, fileIndex, type), null) ?: return null
        val parts = value.split('|', limit = 3)
        if (parts.size != 3) return null
        return Preference(parts[0], parts[1].toIntOrNull() ?: -1, parts[2])
    }

    fun save(context: Context, taskId: String, fileIndex: Int, type: Int, signature: String, index: Int, mode: String = "select") {
        prefs(context).edit().putString(key(taskId, fileIndex, type), "$signature|$index|$mode").apply()
    }

    fun signature(format: Format): String = signature(
        format.label.orEmpty(), format.language.orEmpty(), format.codecs.orEmpty(),
        format.channelCount, format.sampleRate
    )

    /** Resolve by stable track identity first; use the saved index only as a fallback. */
    fun resolveIndex(preference: Preference, signatures: List<String>): Int =
        signatures.indexOf(preference.signature).takeIf { it >= 0 }
            ?: preference.index.takeIf { it in signatures.indices }
            ?: -1

    /** Never leave audio disabled when a saved track disappeared from the completed local copy. */
    fun resolveAudioTrackIndex(preference: Preference?, currentIndex: Int, signatures: List<String>): Int {
        if (signatures.isEmpty()) return -1
        if (preference == null || preference.mode == "auto") return currentIndex.takeIf { it in signatures.indices } ?: 0
        return resolveIndex(preference, signatures).takeIf { it in signatures.indices } ?: 0
    }

    fun signature(label: String, language: String = "", codecs: String = "", channels: Int = -1, sampleRate: Int = -1): String =
        listOf(label, language, codecs, channels.toString(), sampleRate.toString())
            .joinToString("~") { it.trim().lowercase().replace(Regex("\\s+"), " ") }
}
