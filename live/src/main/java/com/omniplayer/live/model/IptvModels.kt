package com.omniplayer.live.model

data class IptvChannel(
    val name: String,
    val url: String,
    val group: String,
    val logo: String,
    val id: String,
    val legacyId: String = "",
    val streamMimeType: String = "",
    val hasVideo: Boolean? = null,
    val hasAudio: Boolean? = null,
    val playbackVerified: Boolean = false,
    val networkMediaConfirmed: Boolean = false,
    val alternateStreams: List<IptvStreamAlternative> = emptyList(),
    val connectionTimeMs: Long? = null
)

data class IptvStreamAlternative(
    val url: String,
    val mimeType: String = "",
    val connectionTimeMs: Long? = null
)

data class IptvWatch(val channel: IptvChannel, val watchedAt: Long)

data class IptvSource(
    val name: String,
    val url: String,
    val optimizeChannelList: Boolean = true
)

data class IptvRankedChannelCandidates(
    val name: String,
    val candidates: List<IptvChannel>
)

object IptvSession {
    @Volatile var channels: List<IptvChannel> = emptyList()
    val selectedStreamByChannel: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap()
}

object IptvChannelIdentity {
    fun stableId(sourceId: String, name: String, url: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("${sourceId.ifBlank { name }}\u0000$url".toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}
