package com.omniplayer.magnet.engine

import com.omniplayer.magnet.protocol.ed2k.Ed2kLink
import java.security.MessageDigest

/** Reject stale task rows using the identity rules for supported link formats. */
object PersistedTaskPolicy {
    fun validIdentity(id: String, source: String): Boolean {
        if (!id.matches(Regex("(?i)(?:[a-f0-9]{32}|[a-f0-9]{40}|[a-f0-9]{64})"))) return false
        if (!source.startsWith("magnet:?", true) && !source.startsWith("http://", true) &&
            !source.startsWith("https://", true) && Ed2kLink.parse(source) == null
        ) return false
        val torrentHash = Regex("(?i)(?:^|[?&])xt=urn:btih:([a-f0-9]{40})(?:&|$)")
            .find(source)?.groupValues?.get(1)
        val ed2kHash = Ed2kLink.parse(source)?.hash
        return when {
            torrentHash != null -> id.equals(torrentHash, true)
            ed2kHash != null -> id.equals(ed2kHash, true)
            else -> id.equals(
                MessageDigest.getInstance("SHA-256").digest(source.toByteArray())
                    .joinToString("") { "%02x".format(it) },
                true
            )
        }
    }
}
