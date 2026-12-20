package com.omniplayer.magnet

import android.content.Context
import android.os.SystemClock
import com.masterwok.simpletorrentandroid.extensions.parsePeerAddress
import com.omniplayer.core.SettingsStore
import org.json.JSONArray
import org.json.JSONObject
import org.libtorrent4j.TcpEndpoint
import org.libtorrent4j.TorrentHandle

/** Peers are resource-specific; arbitrary BT peers cannot serve unrelated hashes. */
object PeerPool {
    private val lastAttempt = mutableMapOf<String, Long>()
    private const val TTL = 7L * 24 * 60 * 60 * 1000
    private const val MAX_CACHED_PEERS = 128
    private const val RECONNECT_INTERVAL_MS = 15_000L

    private data class CachedPeer(val endpoint: String, val seenAt: Long, val contributedAt: Long)

    private val reconnectOrder = compareByDescending<CachedPeer> { it.contributedAt }
        .thenByDescending { it.seenAt }

    @Synchronized
    fun capture(context: Context, id: String, handle: TorrentHandle) {
        val now = System.currentTimeMillis()
        val cached = readCache(context, id, now).associateBy { parsePeerAddress(it.endpoint) }.toMutableMap()
        handle.peerInfo().forEach { peer ->
            val endpoint = peer.ip()
            val address = parsePeerAddress(endpoint) ?: return@forEach
            val contributedAt = if (peer.totalDownload() > 0L) now else cached[address]?.contributedAt ?: 0L
            cached[address] = CachedPeer(endpoint, now, contributedAt)
        }
        val rows = JSONArray()
        cached.values.sortedWith(reconnectOrder).take(MAX_CACHED_PEERS).forEach { peer ->
            rows.put(JSONObject().put("endpoint", peer.endpoint).put("time", peer.seenAt)
                .put("contributedAt", peer.contributedAt))
        }
        MagnetSettingsStore.prefs(context).edit().putString("peers-$id", rows.toString()).apply()
    }

    @Synchronized
    fun reconnect(context: Context, id: String, handle: TorrentHandle): Int {
        val now = SystemClock.elapsedRealtime()
        if (lastAttempt[id]?.let { now - it < RECONNECT_INTERVAL_MS } == true) return 0
        lastAttempt[id] = now
        val active = runCatching { handle.peerInfo().mapNotNull { parsePeerAddress(it.ip()) } }
            .getOrDefault(emptyList()).toMutableSet()
        return readCache(context, id, System.currentTimeMillis()).sortedWith(reconnectOrder).count { peer ->
            val address = parsePeerAddress(peer.endpoint) ?: return@count false
            if (!active.add(address)) return@count false
            val (host, port) = address
            runCatching { handle.swig().connect_peer(TcpEndpoint(host, port).swig()) }.isSuccess
        }
    }

    private fun readCache(context: Context, id: String, now: Long): List<CachedPeer> {
        val stored = MagnetSettingsStore.prefs(context).getString("peers-$id", "[]")
        val rows = runCatching { JSONArray(stored) }.getOrElse { JSONArray() }
        return (0 until rows.length()).mapNotNull { index ->
            val row = rows.optJSONObject(index) ?: return@mapNotNull null
            val endpoint = row.optString("endpoint")
            val seenAt = row.optLong("time")
            if (seenAt <= 0L || now - seenAt > TTL || parsePeerAddress(endpoint) == null) return@mapNotNull null
            val contributedAt = row.optLong("contributedAt").takeIf { it in (now - TTL)..now } ?: 0L
            CachedPeer(endpoint, seenAt, contributedAt)
        }
    }

    @Synchronized
    fun remove(context: Context, id: String) {
        lastAttempt.remove(id)
        MagnetSettingsStore.prefs(context).edit().remove("peers-$id").apply()
    }
}
