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
    @Volatile private var gateway: MediaDownloadGateway? = null

    fun register(value: MediaDownloadGateway) {
        gateway = value
    }

    fun enqueue(context: Context, request: MediaDownloadRequest): Boolean =
        gateway?.enqueue(context, request) != null

    fun resumePending(context: Context, group: String) = gateway?.resumePending(context, group)

    fun tasks(context: Context, group: String): List<MediaDownloadTask> =
        gateway?.tasks(context, group).orEmpty()

    fun trash(context: Context, group: String): List<MediaDownloadTask> =
        gateway?.trash(context, group).orEmpty()

    fun pause(context: Context, id: String) = gateway?.pause(context, id)
    fun resume(context: Context, id: String) = gateway?.resume(context, id)
    fun delete(context: Context, id: String, removeFile: Boolean) = gateway?.delete(context, id, removeFile)
    fun restore(context: Context, id: String) = gateway?.restore(context, id)
    fun purge(context: Context, id: String) = gateway?.purge(context, id)
    fun emptyTrash(context: Context, group: String) = gateway?.emptyTrash(context, group)
    fun open(context: Context, id: String): Boolean = gateway?.open(context, id) ?: false
}
