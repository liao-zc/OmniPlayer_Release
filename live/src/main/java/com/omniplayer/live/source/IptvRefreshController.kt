package com.omniplayer.live

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.omniplayer.live.model.IptvChannel
import com.omniplayer.live.model.IptvSource
import com.omniplayer.live.source.IptvRefreshProgressEstimator
import com.omniplayer.live.source.IptvRefreshProgressRate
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
    val progressRate: IptvRefreshProgressRate = IptvRefreshProgressRate(),
    val finished: Boolean = false,
    val channels: List<IptvChannel>? = null,
    val refreshedAt: Long = 0L,
    val notice: String = "",
    val error: String = ""
)

object IptvRefreshController {
    private val mutableState = MutableStateFlow(IptvRefreshSnapshot())
    private val mutableStates = MutableStateFlow<Map<String, IptvRefreshSnapshot>>(emptyMap())
    private val lastProgressPublishElapsedMs = mutableMapOf<Long, Long>()
    val state: StateFlow<IptvRefreshSnapshot> = mutableState.asStateFlow()
    val states: StateFlow<Map<String, IptvRefreshSnapshot>> = mutableStates.asStateFlow()

    private fun publish(sourceUrl: String, snapshot: IptvRefreshSnapshot) {
        mutableStates.value = mutableStates.value + (sourceUrl to snapshot)
        mutableState.value = snapshot
    }

    private fun update(requestId: Long, transform: (IptvRefreshSnapshot) -> IptvRefreshSnapshot) {
        val entry = mutableStates.value.entries.firstOrNull { it.value.requestId == requestId } ?: return
        val snapshot = transform(entry.value)
        publish(entry.key, snapshot)
    }

    @Synchronized
    fun request(context: Context, source: IptvSource, replaceActive: Boolean): Long {
        val current = mutableStates.value[source.url]
        if (current?.running == true && current.sourceUrl == source.url &&
            current.optimizeChannelList == source.optimizeChannelList && !replaceActive
        ) return current.requestId

        val requestId = SystemClock.elapsedRealtimeNanos().coerceAtLeast(1L)
        val startedAt = SystemClock.elapsedRealtime()
        lastProgressPublishElapsedMs[requestId] = 0L
        publish(source.url, IptvRefreshSnapshot(
            requestId = requestId,
            sourceName = source.name,
            sourceUrl = source.url,
            optimizeChannelList = source.optimizeChannelList,
            running = true,
            startedAtElapsedMs = startedAt,
            phaseStartedAtElapsedMs = startedAt,
            progressRate = IptvRefreshProgressRate(sampledAtElapsedMs = startedAt)
        ))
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
        val current = mutableStates.value[source.url]
        if (current?.requestId != requestId && !(current?.running == true && current.requestId > requestId)) {
            val now = SystemClock.elapsedRealtime()
            lastProgressPublishElapsedMs[requestId] = 0L
            publish(source.url, IptvRefreshSnapshot(
                requestId = requestId,
                sourceName = source.name,
                sourceUrl = source.url,
                optimizeChannelList = source.optimizeChannelList,
                running = true,
                phaseStartedAtElapsedMs = now,
                startedAtElapsedMs = now,
                progressRate = IptvRefreshProgressRate(sampledAtElapsedMs = now)
            ))
        }
    }

    @Synchronized
    internal fun progress(requestId: Long, phase: String, checked: Int, total: Int) {
        update(requestId) { current ->
            if (!current.running) return@update current
            val now = SystemClock.elapsedRealtime()
            val phaseChanged = current.phase != phase
            val nextChecked = if (!phaseChanged) maxOf(current.checked, checked) else checked
            if (!phaseChanged && total > 0 && nextChecked < total &&
                now - lastProgressPublishElapsedMs.getOrDefault(requestId, 0L) < PROGRESS_PUBLISH_INTERVAL_MS
            ) return@update current
            lastProgressPublishElapsedMs[requestId] = now
            val nextRate = if (phaseChanged) {
                IptvRefreshProgressRate(sampledAtElapsedMs = now, sampledChecked = nextChecked)
            } else {
                IptvRefreshProgressEstimator.update(current.progressRate, nextChecked, now)
            }
            current.copy(
                phase = phase,
                checked = nextChecked,
                phaseStartedAtElapsedMs = if (phaseChanged) now else current.phaseStartedAtElapsedMs,
                progressRate = nextRate,
                total = total
            )
        }
    }

    @Synchronized
    internal fun notice(requestId: Long, message: String) {
        update(requestId) { current -> if (current.running) current.copy(notice = message) else current }
    }

    @Synchronized
    internal fun complete(
        requestId: Long,
        channels: List<IptvChannel>,
        refreshedAt: Long,
        notice: String = ""
    ) {
        update(requestId) { current ->
            current.copy(
                running = false,
                checked = current.total,
                finished = true,
                channels = channels,
                refreshedAt = refreshedAt,
                notice = notice,
                error = if (channels.isEmpty()) "当前网络下没有可访问的频道" else ""
            )
        }
    }

    @Synchronized
    internal fun fail(requestId: Long, message: String) {
        update(requestId) { current -> current.copy(running = false, finished = true, channels = null, error = message) }
    }

    private const val PROGRESS_PUBLISH_INTERVAL_MS = 200L
}
