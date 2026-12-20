package com.omniplayer.core.media

import android.content.Context

data class MediaDownloadRequest(
    val id: String,
    val title: String,
    val url: String,
    val sourceName: String,
    val group: String,
    val headers: Map<String, String> = emptyMap()
)

data class MediaDownloadTask(
    val id: String,
    val title: String,
    val url: String,
    val bytes: Long,
    val total: Long,
    val speed: Long,
    val status: String,
    val progress: Int,
    val createdAt: Long,
    val speedSampleAtElapsedMs: Long = 0L
)

interface MediaDownloadGateway {
    fun enqueue(context: Context, request: MediaDownloadRequest): String
    fun resumePending(context: Context, group: String)
    fun tasks(context: Context, group: String): List<MediaDownloadTask>
    fun trash(context: Context, group: String): List<MediaDownloadTask>
    fun pause(context: Context, id: String)
    fun resume(context: Context, id: String)
    fun delete(context: Context, id: String, removeFile: Boolean)
    fun restore(context: Context, id: String)
    fun purge(context: Context, id: String)
    fun emptyTrash(context: Context, group: String)
    fun open(context: Context, id: String): Boolean
}

object MediaDownloadGatewayRegistry {
    private val gateways = java.util.concurrent.ConcurrentHashMap<String, MediaDownloadGateway>()

    fun register(group: String, value: MediaDownloadGateway) {
        require(group.isNotBlank()) { "Download group must not be blank" }
        gateways[group] = value
    }

    fun enqueue(context: Context, request: MediaDownloadRequest): Boolean =
        gateways[request.group]?.enqueue(context, request) != null

    fun resumePending(context: Context, group: String) = gateways[group]?.resumePending(context, group)

    fun tasks(context: Context, group: String): List<MediaDownloadTask> =
        gateways[group]?.tasks(context, group).orEmpty()

    fun trash(context: Context, group: String): List<MediaDownloadTask> =
        gateways[group]?.trash(context, group).orEmpty()

    fun pause(context: Context, group: String, id: String) = gateways[group]?.pause(context, id)
    fun resume(context: Context, group: String, id: String) = gateways[group]?.resume(context, id)
    fun delete(context: Context, group: String, id: String, removeFile: Boolean) = gateways[group]?.delete(context, id, removeFile)
    fun restore(context: Context, group: String, id: String) = gateways[group]?.restore(context, id)
    fun purge(context: Context, group: String, id: String) = gateways[group]?.purge(context, id)
    fun emptyTrash(context: Context, group: String) = gateways[group]?.emptyTrash(context, group)
    fun open(context: Context, group: String, id: String): Boolean = gateways[group]?.open(context, id) ?: false
}
