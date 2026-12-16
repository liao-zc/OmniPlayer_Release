package com.omniplayer

import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.omniplayer.live.IptvRefreshController
import com.omniplayer.live.IptvRefreshService
import com.omniplayer.live.IptvStore
import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.model.IptvSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IptvRefreshFallbackTest {
    @Test
    fun failedRemoteDownloadRebuildsChannelsFromLastDownloadedPlaylistAndShowsNotice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previousSources = IptvStore.sources(context)
        val previousSelection = IptvStore.selectedSource(context)
        val requestId = SystemClock.elapsedRealtimeNanos().coerceAtLeast(1L)
        val sourceUrl = java.io.File(context.cacheDir, "missing-remote-$requestId.m3u").toURI().toString()
        val source = IptvSource("Fallback download $requestId", sourceUrl, optimizeChannelList = false)
        val oldBody = "#EXTM3U\n#EXTINF:-1 group-title=\"Fallback\",Cached channel\nhttp://127.0.0.1:1/cached.ts\n"
        try {
            IptvStore.saveSources(context, listOf(source))
            IptvStore.selectSource(context, source.name)
            IptvStore.cacheSubscriptionSnapshot(context, sourceUrl, oldBody)
            startRefresh(context, requestId, source, optimize = false)

            val result = awaitResult(requestId)

            assertEquals("Cached channel", result.channels?.single()?.name)
            assertTrue(result.notice.contains("上次成功下载的订阅文件"))
        } finally {
            context.stopService(Intent(context, IptvRefreshService::class.java))
            IptvStore.saveSources(context, previousSources)
            previousSelection?.let { IptvStore.selectSource(context, it) }
        }
    }

    @Test
    fun failedChannelRefreshKeepsLastSuccessfulChannelCatalogAndTimestamp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previousSources = IptvStore.sources(context)
        val previousSelection = IptvStore.selectedSource(context)
        val requestId = SystemClock.elapsedRealtimeNanos().coerceAtLeast(1L)
        val sourceUrl = java.io.File(context.cacheDir, "missing-refresh-$requestId.m3u").toURI().toString()
        val source = IptvSource("Fallback channels $requestId", sourceUrl, optimizeChannelList = true)
        val oldBody = "#EXTM3U\n#EXTINF:-1 group-title=\"New\",Unreachable channel\nhttp://127.0.0.1:1/unreachable.ts\n"
        val oldTimestamp = 1_700_000_000_000L
        val previousChannel = IptvChannel("Last good channel", "https://example.test/good.ts", "Last good group", "", "last-good-$requestId")
        try {
            IptvStore.saveSources(context, listOf(source))
            IptvStore.selectSource(context, source.name)
            IptvStore.cacheSubscriptionSnapshot(context, sourceUrl, oldBody)
            IptvStore.savePlaylist(context, sourceUrl, listOf(previousChannel))
            IptvStore.savePlaylistRefresh(context, sourceUrl, oldTimestamp)
            startRefresh(context, requestId, source, optimize = true)

            val result = awaitResult(requestId)

            assertEquals(listOf(previousChannel), result.channels)
            assertEquals(oldTimestamp, result.refreshedAt)
            assertTrue(result.notice.contains("上次成功刷新的频道和分类"))
            assertEquals(listOf(previousChannel), IptvStore.cachedPlaylist(context, sourceUrl))
        } finally {
            context.stopService(Intent(context, IptvRefreshService::class.java))
            IptvStore.saveSources(context, previousSources)
            previousSelection?.let { IptvStore.selectSource(context, it) }
        }
    }

    private fun startRefresh(
        context: android.content.Context,
        requestId: Long,
        source: IptvSource,
        optimize: Boolean
    ) {
        val intent = Intent(context, IptvRefreshService::class.java)
            .putExtra("iptv-refresh-request-id", requestId)
            .putExtra("iptv-refresh-source-name", source.name)
            .putExtra("iptv-refresh-source-url", source.url)
            .putExtra("iptv-refresh-optimize-channel-list", optimize)
        ContextCompat.startForegroundService(context, intent)
    }

    private fun awaitResult(requestId: Long): com.omniplayer.live.IptvRefreshSnapshot {
        val deadline = SystemClock.elapsedRealtime() + 20_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            IptvRefreshController.state.value
                .takeIf { it.requestId == requestId && it.finished }
                ?.let { return it }
            Thread.sleep(100L)
        }
        throw AssertionError("IPTV refresh $requestId did not finish")
    }
}
