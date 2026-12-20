package com.omniplayer.network

import android.content.Context
import android.content.Intent
import com.omniplayer.core.media.MediaDownloadGateway
import com.omniplayer.core.media.MediaDownloadGatewayRegistry
import com.omniplayer.core.media.MediaDownloadRequest
import com.omniplayer.core.media.MediaDownloadTask
import com.omniplayer.media.MediaDownloads
import com.omniplayer.network.model.NetworkVideo
import org.json.JSONObject

object NetworkMediaDownloadGateway : MediaDownloadGateway {
    fun install() = MediaDownloadGatewayRegistry.register("network", this)

    override fun enqueue(context: Context, request: MediaDownloadRequest): String =
        NetworkDownloads.enqueue(
            context,
            NetworkVideo(request.id, request.title, request.url, mediaUrl = request.url),
            request.sourceName,
            request.headers
        )

    override fun resumePending(context: Context, group: String) = NetworkDownloads.resumePending(context)
    override fun tasks(context: Context, group: String): List<MediaDownloadTask> = NetworkDownloads.list(context).map { it.toGatewayTask() }
    override fun trash(context: Context, group: String): List<MediaDownloadTask> = NetworkDownloads.trash(context).map { it.toGatewayTask() }
    override fun pause(context: Context, id: String) = NetworkDownloads.pause(context, id)
    override fun resume(context: Context, id: String) = NetworkDownloads.resume(context, id)
    override fun delete(context: Context, id: String, removeFile: Boolean) = NetworkDownloads.delete(context, id, removeFile)
    override fun restore(context: Context, id: String) = NetworkDownloads.restore(context, id)
    override fun purge(context: Context, id: String) = NetworkDownloads.purgeTrash(context, id)
    override fun emptyTrash(context: Context, group: String) = NetworkDownloads.emptyTrash(context)

    override fun open(context: Context, id: String): Boolean {
        val task = NetworkDownloads.list(context).firstOrNull { it.id == id } ?: return false
        val intent = Intent(context, NetworkPlayerActivity::class.java)
            .putExtra(NetworkPlayerActivity.EXTRA_TITLE, task.title)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE, task.siteName)
            .putExtra(NetworkPlayerActivity.EXTRA_SITE_ID, "network-download")
            .putExtra(NetworkPlayerActivity.EXTRA_HEADERS, JSONObject(task.headers).toString())
            .putExtra(NetworkPlayerActivity.EXTRA_PROGRESS_URL, task.url)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        when {
            task.status == "completed" && (task.path.startsWith("media-cache://") || task.path.startsWith("network-cache://")) ->
                intent.putExtra(NetworkPlayerActivity.EXTRA_URL, task.url)
                    .putExtra(NetworkPlayerActivity.EXTRA_OFFLINE_CACHE_TASK_ID, task.id)
                    .putExtra(NetworkPlayerActivity.EXTRA_OFFLINE_CACHE_ROOT, task.rootPath)
            task.status == "completed" -> intent.putExtra(NetworkPlayerActivity.EXTRA_URL, task.path)
                .putExtra(NetworkPlayerActivity.EXTRA_LOCAL, true)
            else -> intent.putExtra(NetworkPlayerActivity.EXTRA_URL, task.url)
        }
        context.startActivity(intent)
        return true
    }

    private fun com.omniplayer.media.MediaDownloadRecord.toGatewayTask() = MediaDownloadTask(
        id, title, url, bytes, total, speed, status, progress, createdAt, speedSampleAtElapsedMs
    )
}
