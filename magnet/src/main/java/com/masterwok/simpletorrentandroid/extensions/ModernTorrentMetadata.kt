package com.masterwok.simpletorrentandroid.extensions

import org.libtorrent4j.AddTorrentParams
import org.libtorrent4j.Entry
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.swig.entry.data_type
import org.libtorrent4j.swig.libtorrent

/** libtorrent 2.1 stores trackers in add parameters, not mutable torrent_info. */
internal fun TorrentInfo.bencode(
    trackers: List<String> = emptyList(),
    webSeeds: List<String> = emptyList()
): ByteArray {
    val parameters = AddTorrentParams()
    parameters.setTorrentInfo(this)
    parameters.setTrackers(trackers.distinct())
    parameters.setUrlSeeds(webSeeds.distinct())
    val bytes = libtorrent.write_torrent_file_buf_ex(parameters.swig())
    return ByteArray(bytes.size) { bytes.get(it) }
}

internal fun Entry.torrentWebSeeds(): List<String> {
    val urls = dictionary()["url-list"] ?: return emptyList()
    val entries = when (urls.swig().type()) {
        data_type.string_t -> listOf(urls)
        data_type.list_t -> urls.list()
        else -> emptyList()
    }
    return TorrentWebSeedPolicy.httpUrls(entries.filter { it.swig().type() == data_type.string_t }.map { it.string() })
}

internal object TorrentWebSeedPolicy {
    fun httpUrls(urls: List<String>): List<String> = urls.filter {
        it.startsWith("https://", true) || it.startsWith("http://", true)
    }
}
