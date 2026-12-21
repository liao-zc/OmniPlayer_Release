package com.omniplayer.network

import android.content.Context
import com.omniplayer.media.MediaDownloadAddressRefreshRegistry
import com.omniplayer.media.MediaDownloadAddressRefresher
import com.omniplayer.media.MediaDownloadRecord
import com.omniplayer.media.MediaDownloadRefreshContext
import com.omniplayer.media.MediaDownloadRequest
import com.omniplayer.media.MediaDownloads
import com.omniplayer.network.model.NetworkEpisode
import com.omniplayer.network.model.NetworkVideo

typealias NetworkDownloadTask = MediaDownloadRecord
typealias NetworkDownloadRefreshContext = MediaDownloadRefreshContext

/** Network feature adapter for the shared media transfer engine. */
object NetworkDownloads {
    private var addressRefresherInstalled = false

    fun install(context: Context) {
        MediaDownloads.importLegacyStore(context, "network-player-downloads", "network")
        if (addressRefresherInstalled) return
        synchronized(this) {
            if (addressRefresherInstalled) return
            MediaDownloadAddressRefreshRegistry.register(MediaDownloadAddressRefresher { app, task ->
                val refresh = task.refreshContext ?: return@MediaDownloadAddressRefresher null
                val site = NetworkSites.load(app).firstOrNull { it.id == refresh.siteId }
                    ?: NetworkSites.defaults.firstOrNull { it.id == refresh.siteId } ?: return@MediaDownloadAddressRefresher null
                val episode = NetworkEpisode(refresh.episodeId, refresh.episodeTitle, refresh.episodePageUrl)
                val direct = runCatching {
                    NetworkNormalVideoProcessor.refreshDownloadMedia(app, site, episode, refresh.seriesTitle)
                }.getOrNull() ?: return@MediaDownloadAddressRefresher null
                if (!NetworkMediaCandidates.isPublicMedia(direct.url)) return@MediaDownloadAddressRefresher null
                task.copy(url = direct.url, headers = task.headers + direct.headers)
            })
            addressRefresherInstalled = true
        }
    }

    fun activeJobCount(): Int = MediaDownloads.activeJobCount()
    fun list(context: Context): List<NetworkDownloadTask> { install(context); return MediaDownloads.list(context).filter { it.featureId == "network" } }
    fun trash(context: Context): List<NetworkDownloadTask> { install(context); return MediaDownloads.trash(context).filter { it.featureId == "network" } }
    fun migrateLegacyAdaptiveDownloads(context: Context) { install(context); MediaDownloads.migrateLegacyAdaptiveDownloads(context) }
    fun cleanupInterruptedPlaybackCaches(context: Context) = MediaDownloads.cleanupInterruptedPlaybackCaches(context)
    fun resumePending(context: Context, category: String? = null) { install(context); MediaDownloads.resumePending(context, category, "network") }
    fun restore(context: Context, id: String) = MediaDownloads.restore(context, id)
    fun emptyTrash(context: Context) = MediaDownloads.emptyTrash(context)
    fun purgeTrash(context: Context, id: String) = MediaDownloads.purgeTrash(context, id)
    fun pause(context: Context, id: String) = MediaDownloads.pause(context, id)
    fun resume(context: Context, id: String) = MediaDownloads.resume(context, id)
    fun delete(context: Context, id: String, removeFile: Boolean = true) = MediaDownloads.delete(context, id, removeFile)

    fun enqueue(
        context: Context,
        video: NetworkVideo,
        siteName: String,
        headers: Map<String, String> = emptyMap(),
        refreshContext: NetworkDownloadRefreshContext? = null,
        category: String = ""
    ): String {
        install(context)
        return MediaDownloads.enqueue(context, MediaDownloadRequest(
            title = video.title,
            url = video.mediaUrl,
            siteName = siteName,
            rootPath = NetworkSites.downloadPath(context),
            featureId = "network",
            category = category,
            headers = headers,
            refreshContext = refreshContext
        ))
    }
}
