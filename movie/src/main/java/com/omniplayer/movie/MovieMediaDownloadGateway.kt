package com.omniplayer.movie

import android.content.Context
import com.omniplayer.core.FeatureDownloadDirectories
import com.omniplayer.core.media.MediaDownloadGateway
import com.omniplayer.core.media.MediaDownloadGatewayRegistry
import com.omniplayer.core.media.MediaDownloadRequest
import com.omniplayer.core.media.MediaDownloadTask
import com.omniplayer.media.MediaDownloadRequest as EngineRequest
import com.omniplayer.media.MediaDownloads

object MovieMediaDownloadGateway : MediaDownloadGateway {
    fun install() = MediaDownloadGatewayRegistry.register("movie", this)

    override fun enqueue(context: Context, request: MediaDownloadRequest): String {
        val id = MediaDownloads.enqueue(context, EngineRequest(
            title = request.title,
            url = request.url,
            siteName = request.sourceName,
            rootPath = FeatureDownloadDirectories.path(context, "movie"),
            featureId = "movie",
            category = request.group,
            headers = request.headers
        ))
        MovieLibrary.addDownloadHistory(context, MovieRecord(
            request.id, request.title, request.url, request.sourceName,
            provider = null, headers = request.headers
        ))
        return id
    }

    override fun resumePending(context: Context, group: String) {
        val recorded = downloadKeys(context)
        MediaDownloads.list(context).filter { it.featureId == "movie" && it.category == group }
            .filter { (it.title to it.url) !in recorded && it.status in setOf("queued", "downloading") }
            .forEach { MediaDownloads.pause(context, it.id) }
        MediaDownloads.resumePending(context, group, "movie")
    }

    override fun tasks(context: Context, group: String): List<MediaDownloadTask> {
        val recorded = downloadKeys(context)
        return MediaDownloads.list(context)
            .filter { it.featureId == "movie" && it.category == group && (it.title to it.url) in recorded }
            .map { it.toGatewayTask() }
    }

    override fun trash(context: Context, group: String): List<MediaDownloadTask> =
        MediaDownloads.trash(context).filter { it.featureId == "movie" && it.category == group }.map { it.toGatewayTask() }

    override fun pause(context: Context, id: String) = MediaDownloads.pause(context, id)
    override fun resume(context: Context, id: String) = MediaDownloads.resume(context, id)
    override fun delete(context: Context, id: String, removeFile: Boolean) = MediaDownloads.delete(context, id, removeFile)
    override fun restore(context: Context, id: String) = MediaDownloads.restore(context, id)
    override fun purge(context: Context, id: String) = MediaDownloads.purgeTrash(context, id)

    override fun emptyTrash(context: Context, group: String) {
        MediaDownloads.trash(context).filter { it.featureId == "movie" && it.category == group }
            .forEach { MediaDownloads.purgeTrash(context, it.id) }
    }

    override fun open(context: Context, id: String): Boolean {
        val task = MediaDownloads.list(context).firstOrNull { it.id == id && it.featureId == "movie" } ?: return false
        MoviePlayerActivity.launch(context, task)
        return true
    }

    private fun downloadKeys(context: Context): Set<Pair<String, String>> =
        MovieLibrary.downloadRecords(context).mapTo(HashSet()) { it.title to it.url }

    private fun com.omniplayer.media.MediaDownloadRecord.toGatewayTask() = MediaDownloadTask(
        id = id, title = title, url = url, bytes = bytes, total = total, speed = speed,
        status = status, progress = progress, createdAt = createdAt,
        speedSampleAtElapsedMs = speedSampleAtElapsedMs
    )
}
