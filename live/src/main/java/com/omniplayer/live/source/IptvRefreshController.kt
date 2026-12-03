package com.omniplayer.live

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.model.IptvSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class IptvRefreshSnapshot(
    val requestId: Long = 0L,
    val sourceName: String = "",
    val sourceUrl: String = "",
    val optimizeChannelList: Boolean = true,
    val running: Boolean = false,
    val phase: String = "准备刷新",
    val checked: Int = 0,
    val total: Int = 0,
    val startedAtElapsedMs: Long = 0L,
    val phaseStartedAtElapsedMs: Long = 0L,
    val finished: Boolean = false,
    val channels: List<IptvChannel>? = null,
    val refreshedAt: Long = 0L,
    val error: String = ""
)

object IptvRefreshController {
    private val mutableState = MutableStateFlow(IptvRefreshSnapshot())
    val state: StateFlow<IptvRefreshSnapshot> = mutableState.asStateFlow()

    @Synchronized
    fun request(context: Context, source: IptvSource, replaceActive: Boolean): Long {
        val current = mutableState.value
        if (current.running && current.sourceUrl == source.url &&
            current.optimizeChannelList == source.optimizeChannelList && !replaceActive
        ) return current.requestId

        val requestId = SystemClock.elapsedRealtimeNanos().coerceAtLeast(1L)
        val startedAt = SystemClock.elapsedRealtime()
        mutableState.value = IptvRefreshSnapshot(
            requestId = requestId,
            sourceName = source.name,
            sourceUrl = source.url,
            optimizeChannelList = source.optimizeChannelList,
            running = true,
            startedAtElapsedMs = startedAt,
            phaseStartedAtElapsedMs = startedAt
        )
        val intent = Intent(context, IptvRefreshService::class.java)
            .putExtra(IptvRefreshService.EXTRA_REQUEST_ID, requestId)
            .putExtra(IptvRefreshService.EXTRA_SOURCE_NAME, source.name)
            .putExtra(IptvRefreshService.EXTRA_SOURCE_URL, source.url)
            .putExtra(
                IptvRefreshService.EXTRA_OPTIMIZE_CHANNEL_LIST,
                source.optimizeChannelList
            )
        runCatching { ContextCompat.startForegroundService(context, intent) }
            .onFailure { fail(requestId, "无法在后台启动刷新：${it.localizedMessage ?: "服务启动失败"}") }
        return requestId
    }

    @Synchronized
    internal fun restoreRunningRequest(requestId: Long, source: IptvSource) {
        if (mutableState.value.requestId != requestId) {
            mutableState.value = IptvRefreshSnapshot(
                requestId = requestId,
                sourceName = source.name,
                sourceUrl = source.url,
                optimizeChannelList = source.optimizeChannelList,
                running = true,
                phaseStartedAtElapsedMs = SystemClock.elapsedRealtime(),
                startedAtElapsedMs = SystemClock.elapsedRealtime()
            )
        }
    }

    @Synchronized
    internal fun progress(requestId: Long, phase: String, checked: Int, total: Int) {
        val current = mutableState.value
        if (current.requestId == requestId && current.running) {
            val phaseChanged = current.phase != phase
            mutableState.value = current.copy(
                phase = phase,
                checked = if (!phaseChanged) maxOf(current.checked, checked) else checked,
                phaseStartedAtElapsedMs = if (phaseChanged) SystemClock.elapsedRealtime() else current.phaseStartedAtElapsedMs,
                total = total
            )
        }
    }

    @Synchronized
    internal fun complete(requestId: Long, channels: List<IptvChannel>, refreshedAt: Long) {
        val current = mutableState.value
        if (current.requestId == requestId) {
            mutableState.value = current.copy(
                running = false,
                checked = current.total,
                finished = true,
                channels = channels,
                refreshedAt = refreshedAt,
                error = if (channels.isEmpty()) "当前网络下没有可访问的频道" else ""
            )
        }
    }

    @Synchronized
    internal fun fail(requestId: Long, message: String) {
        val current = mutableState.value
        if (current.requestId == requestId) {
            mutableState.value = current.copy(running = false, finished = true, channels = null, error = message)
        }
    }
}
