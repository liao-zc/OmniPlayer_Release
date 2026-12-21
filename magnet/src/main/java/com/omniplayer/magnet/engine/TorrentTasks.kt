package com.omniplayer.magnet

import com.omniplayer.magnet.protocol.ed2k.Ed2kLink
import com.omniplayer.magnet.protocol.ed2k.Ed2kDownloadBackend
import com.omniplayer.magnet.engine.PersistedTaskPolicy
import com.omniplayer.magnet.model.*
import com.omniplayer.magnet.engine.StoredDataPolicy
import com.omniplayer.magnet.engine.StoredFileRequirement
import com.omniplayer.magnet.engine.PlaybackSelectionPolicy
import com.omniplayer.magnet.engine.TaskDownloadStatePolicy
import com.omniplayer.magnet.engine.TaskFilePathPolicy
import com.omniplayer.magnet.engine.TorrentFileManagementPolicy
import com.omniplayer.core.*
import com.omniplayer.core.media.MediaHttpTimeouts
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import androidx.compose.runtime.*
import org.libtorrent4j.*
import org.libtorrent4j.swig.settings_pack
import com.masterwok.simpletorrentandroid.*
import com.masterwok.simpletorrentandroid.extensions.bencode
import com.masterwok.simpletorrentandroid.extensions.torrentWebSeeds
import com.masterwok.simpletorrentandroid.contracts.TorrentSessionListener
import com.masterwok.simpletorrentandroid.models.TorrentSessionStatus
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Sessions belong to a foreground service, never to an Activity. */
object TorrentTasks {
    val tasks = mutableStateMapOf<String, TorrentTask>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var context: Context
    private var initialized = false
    private var multicastLock: WifiManager.MulticastLock? = null
    var serviceRunning = false
    private const val DELETED_TASKS = "explicitly-deleted-task-ids"
    // Container-index probe states stored on TorrentTask.indexTailStart.
    private const val INDEX_TAIL_UNPROBED = -3L
    private const val INDEX_TAIL_HEAD = -1L
    private const val INDEX_TAIL_OTHER = -2L
    private const val TAIL_PROBE_BYTES = 128 * 1024
    // Fallback window for containers whose index offset we cannot pin down
    // (Matroska cues, AVI idx1). Kept generous so a 4 MB moov is never truncated.
    private const val TAIL_FALLBACK_WINDOW = 8L * 1024 * 1024
    // Hard cap on how many pieces we stamp deadlines on when we know the exact
    // trailing index range, so a pathological moov cannot flood the scheduler.
    private const val TAIL_MAX_PIECES = 256
    // Head index window for containers whose head layout we cannot measure
    // (Matroska Info/Tracks, AVI headers, FLV, MPEG-TS, ASF).
    private const val HEAD_FALLBACK_WINDOW = 8L * 1024 * 1024
    // When the index is known to trail the media only the leading ftyp/mdat header
    // is needed up front; keep it small so the tail index keeps top bandwidth.
    private const val HEAD_MINIMUM_EXTENT = 1L * 1024 * 1024
    private const val HEAD_MAX_PIECES = 256

    private fun deletedTaskIds(c: Context): Set<String> =
        MagnetSettingsStore.prefs(c).getStringSet(DELETED_TASKS, emptySet()).orEmpty().toSet()

    fun wasExplicitlyDeleted(c: Context, taskId: String): Boolean = taskId in deletedTaskIds(c)

    fun isDownloading(task: TorrentTask): Boolean = TaskDownloadStatePolicy.isDownloading(
        download = task.download,
        paused = task.paused,
        complete = task.complete,
        cancelled = task.cancelled,
        clearing = task.clearing,
        stopping = task.stopping,
        queued = task.queued
    )

    private fun clearDeletedMarker(taskId: String) {
        val ids = deletedTaskIds(context).toMutableSet()
        if (ids.remove(taskId)) MagnetSettingsStore.prefs(context).edit().putStringSet(DELETED_TASKS, ids).commit()
    }

    private fun markDeleted(taskId: String) {
        val ids = deletedTaskIds(context).toMutableSet()
        if (ids.add(taskId)) MagnetSettingsStore.prefs(context).edit().putStringSet(DELETED_TASKS, ids).commit()
    }
    private val bootstrapTrackers = listOf(
        "udp://tracker.opentrackr.org:1337/announce",
        "udp://open.stealth.si:80/announce", "udp://tracker.torrent.eu.org:451/announce",
        "udp://exodus.desync.com:6969/announce", "udp://open.demonii.com:1337/announce",
        "http://tracker.opentrackr.org:1337/announce",
        "http://open.acgtracker.com:1096/announce")
    @Volatile private var trackers = bootstrapTrackers
    private var trackerRefreshJob: Job? = null

    fun initialize(c: Context) {
        context = c.applicationContext
        acquireMulticastLock()
        initialized = true
        restorePersistedTasks(c)
        refreshPublicTrackers(context)
    }

    fun refreshPublicTrackers(c: Context) {
        if (trackerRefreshJob?.isActive == true) return
        val appContext = c.applicationContext
        trackerRefreshJob = scope.launch {
            val local = withContext(Dispatchers.IO) { TrackerDirectory.localList(appContext) }
            applyPublicTrackers(local)
            val refreshed = TrackerDirectory.refresh(appContext)
            if (refreshed.isNotEmpty()) applyPublicTrackers(refreshed)
        }
    }

    private suspend fun applyPublicTrackers(values: List<String>) {
        val updated = (bootstrapTrackers + values).distinct()
        val added = updated - trackers.toSet()
        trackers = updated
        if (added.isEmpty()) return
        val activeTasks = tasks.values.toList()
        withContext(Dispatchers.IO) {
            activeTasks.forEach { task ->
                synchronized(task.nativeLock) {
                    val handle = task.handle ?: return@synchronized
                    if (!handle.isValid || task.cancelled || task.complete ||
                        handle.torrentFile()?.isPrivate == true) return@synchronized
                    val existing = handle.trackers().map { it.url() }.toSet()
                    val missing = added.filterNot(existing::contains)
                    missing.forEach { handle.addTracker(AnnounceEntry(it)) }
                    if (missing.isNotEmpty() && !task.paused && !task.queued) handle.forceReannounce()
                }
            }
        }
    }

    /**
     * UPnP 端口映射靠 SSDP 组播发现路由器；Android 默认在硬件层过滤组播包，
     * 不持锁时收不到路由器回复，映射永远建不起来。NAT-PMP 是网关直连，不受影响。
     */
    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        runCatching {
            val wifi = context.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            multicastLock = wifi.createMulticastLock("omniplayer-upnp").apply {
                setReferenceCounted(false)
                acquire()
            }
        }
    }

    /** Load state restored from shared storage after runtime storage access is granted. */
    private fun restorePersistedTasks(c: Context) {
        val saved = runCatching { JSONArray(MagnetSettingsStore.prefs(c).getString("torrent-tasks", "[]")) }.getOrDefault(JSONArray())
        for (i in 0 until saved.length()) runCatching {
            val row = saved.getJSONObject(i)
            val id = row.getString("id")
            val source = normalizeP2pResourceUri(row.getString("source")) ?: row.getString("source")
            if (wasExplicitlyDeleted(c, id)) return@runCatching
            if (!PersistedTaskPolicy.validIdentity(id, source) || tasks.containsKey(id)) return@runCatching
            val restoredFolder = MagnetStoragePaths.durableTaskPath(c, row.getString("folder"))
            val task = TorrentTask(id, source, row.getString("title"),
                restoredFolder, row.getBoolean("download"))
            task.retainedCache = row.optBoolean("retainedCache", row.getBoolean("download"))
            task.downloadCreatedAt = row.optLong("downloadCreatedAt", if (task.download) task.startedAt else 0L)
            task.paused = row.optBoolean("paused")
            task.complete = row.optBoolean("complete")
            task.verifiedComplete = row.optBoolean("verifiedComplete")
            task.unplayableReason = row.optString("unplayableReason")
            task.selected = row.optJSONArray("selected")?.let { a -> (0 until a.length()).map { a.getInt(it) }.toSet() } ?: emptySet()
            task.playingIndex = row.optInt("playing", -1)
            task.deletedFiles = row.optJSONArray("deletedFiles")?.let { a -> (0 until a.length()).map { a.getInt(it) }.toSet() } ?: emptySet()
            task.files = row.optJSONArray("files")?.let { a -> (0 until a.length()).map { n -> a.getJSONObject(n).let { f -> TaskFile(f.getInt("index"), f.getString("path"), f.getLong("size"), f.optLong("done")) } } } ?: emptyList()
            Ed2kLink.parse(source)?.takeIf { task.files.isEmpty() }?.let { link ->
                task.files = listOf(TaskFile(0, link.name, link.size, Ed2kDownloadBackend.downloadedBytes(link)))
                task.selected = setOf(0)
                task.playingIndex = 0
                task.total = link.size
            }
            task.destination = row.optString("destination").takeIf { it.isNotBlank() }?.let { MagnetStoragePaths.durableTaskPath(c, it) }
            if (task.retainedCache && task.folder.canonicalPath == MagnetStoragePaths.taskFolder(c, true, task.id).canonicalPath) task.destination = null
            task.cancelled = row.optBoolean("cancelled")
            if (!task.download && !task.retainedCache) {
                task.cancelled = true; task.paused = true
            }
            // Completion can only be trusted when libtorrent itself hashed every
            // wanted piece before the app was closed. A file's on-disk length is
            // NOT proof of completion: libtorrent pre-allocates full-length sparse
            // files, so a partly downloaded torrent still reports the full declared
            // size. Mistaking that length for completion marked every task as done,
            // stopped it from resuming and made playback show only the region that
            // had actually been downloaded.
            if (task.files.isNotEmpty() && !task.cancelled) {
                val roots = listOfNotNull(task.folder, task.destination)
                if (task.complete && task.verifiedComplete) {
                    // Genuinely complete: trust disk length so we skip a needless
                    // re-hash and keep the local playback asset immediately.
                    val reconciled = task.files.map { file ->
                        if (file.size > 0L && file.done < file.size && roots.any { root ->
                                runCatching { File(root, file.path).let { it.isFile && it.length() >= file.size } }.getOrDefault(false)
                            }) file.copy(done = file.size) else file
                    }
                    if (reconciled != task.files) task.files = reconciled
                    task.complete = allWantedFilesPresent(task)
                } else {
                    // Never confirmed complete by the engine, or completed by a
                    // build that trusted a sparse file. An inflated byte counter
                    // only happens on the false-completion path, so drop it there
                    // and let libtorrent start, re-hash and resume the missing
                    // pieces. Normally-incomplete tasks keep their honest progress.
                    val falselyComplete = task.complete
                    task.complete = false
                    if (falselyComplete) {
                        task.files = task.files.map { file ->
                            if (file.size > 0L && file.done >= file.size) file.copy(done = 0L) else file
                        }
                        // It was paused only because of the false completion;
                        // resume so libtorrent can verify on-disk pieces and
                        // continue downloading the remainder.
                        task.paused = false
                        task.completionPaused = false
                    }
                }
                if (task.complete) {
                    task.paused = true
                    task.queued = false
                    task.completionPaused = true
                } else {
                    task.verifiedComplete = false
                }
            }
            task.status = task.unplayableReason.ifBlank {
                when {
                    task.complete -> "下载完成"
                    task.cancelled -> "已取消，已下载文件保留"
                    task.paused -> "已暂停"
                    else -> "正在恢复并校验下载文件…"
                }
            }
            tasks[task.id] = task
        }
        LibraryStore.pruneOrphanDownloads(c, tasks.keys)
        persist()
    }

    /** Rebase in-memory task paths after the user grants shared-storage access. */
    suspend fun migrateStorageRoots(c: Context) {
        if (!initialized) return
        val snapshot = tasks.values.toList()
        val rebased = withContext(Dispatchers.IO) {
            snapshot.map { task ->
                Triple(
                    task,
                    MagnetStoragePaths.durableTaskPath(context, task.folder.absolutePath),
                    task.destination?.let { MagnetStoragePaths.durableTaskPath(context, it.absolutePath) }
                )
            }
        }
        withContext(Dispatchers.Main.immediate) {
            rebased.forEach { (task, folder, destination) ->
                if (tasks[task.id] === task) {
                    task.folder = folder
                    task.destination = destination
                }
            }
            persist()
        }
    }
    private fun hasData(folder: File) = folder.isDirectory && folder.walkTopDown().any { it.isFile && it.length() > 0 }
    fun obtain(c: Context, raw: String, title: String, download: Boolean): TorrentTask {
        initialize(c)
        val source = normalizeP2pResourceUri(raw) ?: raw
        require(source.startsWith("magnet:?", true) || source.startsWith("https://") || source.startsWith("http://") || Ed2kLink.parse(source) != null) { "资源链接无效" }
        val id = Regex("(?i)xt=urn:btih:([0-9a-f]{40})").find(source)?.groupValues?.get(1)?.lowercase()
            ?: Ed2kLink.parse(source)?.hash
            ?: MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).joinToString("") { "%02x".format(it) }
        require(tasks[id]?.clearing != true) { "当前资源正在清理，请稍后重试解析" }
        if (download) clearDeletedMarker(id)
        val task = tasks[id] ?: run {
            // Reuse existing download data before migrating historical playback data.
            val downloadFolder = MagnetStoragePaths.taskFolder(c, true, id)
            val cacheFolder = MagnetStoragePaths.existingTaskFolder(c, false, id)
            if (cacheFolder != null && hasData(cacheFolder)) SettingsStore.relocateDirectory(cacheFolder, downloadFolder)
            val folder = when {
                Ed2kLink.parse(source) != null -> downloadFolder
                hasData(downloadFolder) -> downloadFolder
                cacheFolder != null && hasData(cacheFolder) -> cacheFolder
                else -> MagnetStoragePaths.taskFolder(c, true, id)
            }
            TorrentTask(id, source, title.ifBlank { titleFromSource(source) }, folder, download).also { created ->
                Ed2kLink.parse(source)?.let { link ->
                    created.files = listOf(TaskFile(0, link.name, link.size))
                    created.selected = setOf(0)
                    created.playingIndex = 0
                    created.total = link.size
                }
                tasks[id] = created
            }
        }
        Regex("(?i)[?&]so=(\\d+)(?:&|$)").find(source)?.groupValues?.get(1)?.toIntOrNull()?.let {
            task.selected = if (task.download || task.retainedCache) task.selected + it else setOf(it); task.deletedFiles = task.deletedFiles - it; task.playingIndex = it
        }
        // Reopening the same hash must not discard newly pasted discovery sources.
        var hasNewWebSeed = false
        if (source.startsWith("magnet:?", true) && task.source.startsWith("magnet:?", true)) {
            val incoming = source.substringAfter('?').split('&').filter {
                it.startsWith("tr=", true) || it.startsWith("x.pe=", true) || it.startsWith("ws=", true)
            }
            val original = task.source.substringAfter('?').split('&').toSet()
            val additional = incoming.filter { it !in original }.distinct()
            if (additional.isNotEmpty()) {
                task.source += additional.joinToString("") { "&$it" }
                val webSeeds = additional.filter { it.startsWith("ws=", true) }
                    .mapNotNull { runCatching { java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8") }.getOrNull() }
                    .filter { it.startsWith("https://", true) || it.startsWith("http://", true) }
                hasNewWebSeed = webSeeds.isNotEmpty()
                if (hasNewWebSeed) synchronized(task.nativeLock) {
                    task.engine?.addWebSeeds(task.handle, webSeeds)
                }
                task.handle?.let { handle ->
                    additional.filter { it.startsWith("tr=", true) }.forEach {
                        runCatching { handle.addTracker(AnnounceEntry(java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8"))) }
                    }
                    connectExplicitPeers(task, handle)
                    handle.forceReannounce(0, -1, TorrentHandle.IGNORE_MIN_INTERVAL); handle.forceDHTAnnounce()
                }
            }
        }
        task.lastUsed = System.currentTimeMillis()
        if (task.cancelled && !task.clearing) { task.cancelled = false; task.paused = false; task.queued = true; task.files = emptyList() }
        if (task.paused && task.files.isEmpty() && !task.clearing) { task.paused = false; task.queued = true }
        if (download) {
            if (task.downloadCreatedAt <= 0L) task.downloadCreatedAt = System.currentTimeMillis()
            recordHistory(task,"下载")
            if (!task.download) {
                task.destination = MagnetStoragePaths.taskFolder(c, true, id)
            }
            task.download = true; task.retainedCache = true
        }
        persist()
        // Reopening a complete verified file must stay entirely local. Starting
        // the BT service here was re-announcing peers before the local player
        // had even opened the cached file.
        // The persisted `complete` flag can lag one task-state write behind the
        // verified files. Check disk truth before starting the service, or a
        // replay can announce peers before the local-file path is selected.
        if (allWantedFilesPresent(task)) {
            task.complete = true
            task.cancelled = false
            task.paused = true
            task.queued = false
            task.completionPaused = true
            task.status = "下载完成，等待本地播放"
            persist()
            return task
        }
        if (hasNewWebSeed && task.unplayableReason.isNotBlank()) {
            retryUnplayable(c, task)
            return task
        }
        val service = Intent(c, DownloadService::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 26) c.startForegroundService(service) else c.startService(service)
        return task
    }

    /** Derive a distinct display name from the link so tasks never share the «磁力资源» placeholder. */
    private fun titleFromSource(source: String): String {
        Ed2kLink.parse(source)?.let { return it.name }
        Regex("(?i)[?&]dn=([^&]+)").find(source)?.groupValues?.get(1)?.let { raw ->
            val decoded = runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrNull()?.trim()
            if (!decoded.isNullOrEmpty() && decoded != "磁力资源") return decoded
        }
        val hash = Regex("(?i)xt=urn:btih:([a-f0-9]{8})").find(source)?.groupValues?.get(1)
        return if (hash != null) "资源 ${hash.lowercase()}" else "任务 ${System.currentTimeMillis() % 100000}"
    }

    fun taskIdForSource(raw: String): String {
        val source = normalizeP2pResourceUri(raw) ?: raw
        Ed2kLink.parse(source)?.let { return it.hash }
        Regex("(?i)xt=urn:btih:([0-9a-f]{40})").find(source)?.groupValues?.get(1)?.let { return it.lowercase() }
        return MessageDigest.getInstance("SHA-256").digest(source.toByteArray()).joinToString("") { "%02x".format(it) }
    }
    fun schedule() {
        if (!initialized) return
        var stateChanged = false
        trimCaches()
        if (!serviceRunning) return
        for (download in listOf(true, false)) {
            val order = TaskLanePolicy.dispatchOrder(download)
            var active = TaskLanePolicy.activeCount(tasks.values, download)
            val limit = if (download) SettingsStore.maxDownloads(context) else MagnetSettingsStore.maxCaches(context)
            if (active > limit) {
                // Evict the lowest-priority tasks first: never drop a playing task,
                // and for downloads keep the earliest click while the newest waits.
                for (task in tasks.values.filter { it.download == download && TaskLanePolicy.active(it) }.sortedWith(order.reversed())) {
                    if (active <= limit) break
                    task.queued = true; pauseTransfer(task); task.status = "排队中：并发数量已调整"; active--; stateChanged = true
                }
            }
            val lane = tasks.values.filter { it.download == download }
            val waitingPlayback = lane.firstOrNull { TaskLanePolicy.playbackPriority(it) && it.queued && !it.stopping && !it.clearing }
            if (active >= limit && waitingPlayback != null) {
                // Preemption keeps a playing task absolutely first; the newest
                // click (lowest priority) yields its slot.
                val victim = lane.filter { TaskLanePolicy.active(it) && !TaskLanePolicy.playbackPriority(it) }.sortedWith(order.reversed()).firstOrNull()
                if (victim != null) {
                    victim.queued = true
                    pauseTransfer(victim)
                    victim.status = "播放任务优先，当前任务已排队"
                    stateChanged = true
                    active--
                }
            }
            // Highest priority starts first: playing tasks, then earliest download click.
            for (task in lane.sortedWith(order)) {
                if (task.cancelled || task.stopping || task.clearing || task.paused || task.moving) continue
                if (task.engine != null) {
                    if (task.queued && TaskLanePolicy.canDispatchQueued(active, limit, task.complete)) { task.queued = false; resumeEngine(task); if (!task.complete) active++; stateChanged = true }
                    continue
                }
                if (task.job?.isActive == true) {
                    if (task.queued) {
                        if (TaskLanePolicy.canDispatchQueued(active, limit, task.complete)) {
                            task.queued = false
                            resumeEngine(task)
                            if (!task.complete) active++
                            stateChanged = true
                        } else {
                            pauseTransfer(task)
                        }
                    }
                    continue
                }
                if (task.complete && task.viewers == 0) continue
                if (!TaskLanePolicy.canDispatchQueued(active, limit, task.complete)) { if (!task.queued) stateChanged = true; task.queued = true; task.status = "排队中：已达到该类任务数量 $limit"; continue }
                task.queued = false
                task.status = "正在连接种子并获取文件信息…"
                stateChanged = true
                if (!task.complete) active++
                start(task)
            }
        }
        if (stateChanged) persist()
    }
    private fun connectExplicitPeers(task: TorrentTask, handle: TorrentHandle) {
                            // jlibtorrent 1.2 does not import the standard x.pe extension.
                            Regex("[?&]x[.]pe=([^&]+)").findAll(task.source).forEach { match ->
                                runCatching {
                                    val endpoint = java.net.URLDecoder.decode(match.groupValues[1], "UTF-8")
                                    val port = endpoint.substringAfterLast(':').toInt()
                                    val ip = endpoint.substringBeforeLast(':').removePrefix("[").removeSuffix("]")
                                    require(port in 1..65535)
                                    handle.swig().connect_peer(TcpEndpoint(ip, port).swig())
                                }
                            }
    }
    private fun setMetadataPriorities(handle: TorrentHandle, task: TorrentTask) {
        val info = handle.torrentFile() ?: return
        val f = info.files()
        val rows = (0 until f.numFiles()).map { TaskFile(it, f.filePath(it), f.fileSize(it)) }
        val selected = task.selected.filter { it in rows.indices && it !in task.deletedFiles }.toSet().ifEmpty { rows.filter { it.index !in task.deletedFiles }.let { available -> (available.filter { it.video }.maxByOrNull { it.size } ?: available.maxByOrNull { it.size })?.let { setOf(it.index) } ?: emptySet() } }
        handle.prioritizeFiles(Array(rows.size) { if (it in selected) Priority.DEFAULT else Priority.IGNORE })
    }
    private fun start(task: TorrentTask) {
        if (Ed2kLink.parse(task.source) != null) {
            startEd2k(task)
            return
        }
        task.job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    task.folder.mkdirs()
                    task.files = emptyList()
                    val sessionStateFile = File(context.filesDir, "torrent-session-state-${task.id}.bin")
                    val legacySessionState = File(context.filesDir, "torrent-session-state-v2.bin")
                    if (!sessionStateFile.exists() && legacySessionState.isFile) {
                        runCatching { legacySessionState.copyTo(sessionStateFile, overwrite = false) }
                    }
                    val options = TorrentSessionOptions(downloadLocation = task.folder, onlyDownloadLargestFile = false,
                        shouldStream = false, streamBufferSize = 4, enableLogging = false, dhtNodeMinimum = 0,
                        downloadRateLimit = 0, uploadRateLimit = 0, connectionsLimit = 300,
                        // 复用上次保存的 DHT 路由表，跳过冷启动的 bootstrap 空窗期。
                        // 文件名带 libtorrent 大版本号，升级引擎后自动丢弃旧格式状态。
                        sessionStateFile = sessionStateFile)
                    // Keep several independently operated bootstrap routers. A short
                    // override here used to discard libtorrent's broader defaults.
                    options.settingsPack.setString(settings_pack.string_types.dht_bootstrap_nodes.swigValue(),
                        "router.bittorrent.com:6881,dht.transmissionbt.com:6881,router.utorrent.com:6881," +
                            "dht.libtorrent.org:25401,dht.aelitis.com:6881,router.bitcomet.com:6881,router.silotis.us:6881")
                    // 16 MiB per active session; queue limits already bound memory usage.
                    // libtorrent 2 uses the OS page cache instead of the removed 1.x cache_size.
                    options.settingsPack.listenInterfaces("0.0.0.0:0,[::]:0")
                    // 每秒新建连接数从默认 30 提到 50，起播阶段更快铺满连接。
                    options.settingsPack.setInteger(settings_pack.int_types.connection_speed.swigValue(), 50)
                    // 连接超时从默认 15s 缩短到 10s，死节点更快释放槽位给活节点。
                    options.settingsPack.setInteger(settings_pack.int_types.peer_connect_timeout.swigValue(), 10)
                    // 分片 block 请求超时从默认 60s 缩短到 20s。播放位置的分片一旦被
                    // 死节点占住请求，若等满 60s 顺序下载器早已跳过它继续往后跑，
                    // 表现为“进度在涨但当前画面卡住”。20s 让这些 block 及时回到
                    // 调度池重新分配给活节点，保证边下边播不断流。
                    options.settingsPack.setInteger(settings_pack.int_types.request_timeout.swigValue(), 20)
                    // 更多上传槽位换取更多对端互传（公共种子的下载速度主要靠这个）。
                    options.settingsPack.setInteger(settings_pack.int_types.unchoke_slots_limit.swigValue(), 20)
                    // 公共网络里相当一部分 peer 只接受加密握手（严格反吸血客户端、
                    // 老版本客户端）。出站强制加密才能连上这批对端；入站仍保持可选
                    // 加密，避免把只支持明文的客户端拒之门外。
                    options.settingsPack.setInteger(settings_pack.int_types.out_enc_policy.swigValue(), 2)
                    // 老客户端（含部分国产客户端）只实现 RC4 加密握手，优先 RC4
                    // 可提高这类对端的握手成功率。
                    options.settingsPack.setBoolean(settings_pack.bool_types.prefer_rc4.swigValue(), true)
                    for (flag in listOf(settings_pack.bool_types.enable_dht, settings_pack.bool_types.enable_lsd,
                        settings_pack.bool_types.enable_upnp, settings_pack.bool_types.enable_natpmp,
                        settings_pack.bool_types.enable_incoming_tcp, settings_pack.bool_types.enable_outgoing_tcp,
                        settings_pack.bool_types.enable_incoming_utp, settings_pack.bool_types.enable_outgoing_utp)) {
                        options.settingsPack.setBoolean(flag.swigValue(), true)
                    }
                    // 5s 的重连间隔对公共网络过于激进，频繁重试会挤占新建连接配额。
                    options.settingsPack.setInteger(settings_pack.int_types.min_reconnect_time.swigValue(), 10)
                    options.settingsPack.setBoolean(settings_pack.bool_types.announce_to_all_tiers.swigValue(), true)
                    options.settingsPack.setBoolean(settings_pack.bool_types.announce_to_all_trackers.swigValue(), true)
                    // Both transports must be available immediately on real mobile networks.
                    options.settingsPack.setBoolean(settings_pack.bool_types.enable_outgoing_utp.swigValue(), true)
                    task.transportFallbackUsed = false; task.transportRecoveryAt = 0L
                    task.encryptionBoostUsed = false; task.lowSupplySince = 0L
                    task.outgoingUtp = true; task.lastPayloadAt = System.currentTimeMillis()
                    val engine = TorrentSession(options)
                    task.engine = engine
                    engine.onFilePrioritiesApplied = {
                        scope.launch {
                            if (task.engine === engine && !task.cancelled && !task.complete) {
                                applyPriorities(task, refreshFilePriorities = false)
                            }
                        }
                    }
                    engine.listener = object : QuietTorrentListener() {
                        override fun onPieceFinished(handle: TorrentHandle, state: TorrentSessionStatus) {
                            synchronized(task.pieceAvailabilitySignal) { task.pieceAvailabilitySignal.notifyAll() }
                        }
                        override fun onAddTorrent(handle: TorrentHandle, state: TorrentSessionStatus) {
                            synchronized(task.nativeLock) { task.handle = engine.retainHandle(handle) }
                            synchronized(task.pieceAvailabilitySignal) { task.pieceAvailabilitySignal.notifyAll() }
                            handle.setDownloadLimit(0); handle.setUploadLimit(0)
                            connectExplicitPeers(task, handle)
                            // Saved endpoints let a restart resume before the fresh
                            // DHT routing table has warmed up.
                            PeerPool.reconnect(context, task.id, handle)
                            setMetadataPriorities(handle, task)
                            handle.forceReannounce(); handle.forceDHTAnnounce()
                        }
                        override fun onMetadataReceived(handle: TorrentHandle, state: TorrentSessionStatus) {
                            if (!TorrentMetadataPolicy.shouldAttachMetadata(
                                    isCurrentSession = task.engine === engine,
                                    isCancelled = task.cancelled,
                                    handleValid = handle.isValid
                                )) return
                            val retainedHandle = engine.retainHandle(handle) ?: return
                            // The HTTP metadata fallback temporarily clears this reference before
                            // supplying metainfo. Reattach it here so the scheduler and player can
                            // see the now-readable torrent instead of waiting forever.
                            synchronized(task.nativeLock) { task.handle = retainedHandle }
                            setMetadataPriorities(handle, task)
                            synchronized(task.pieceAvailabilitySignal) { task.pieceAvailabilitySignal.notifyAll() }
                        }
                    }
                    val metadataFile = File(context.filesDir, "${task.id}.torrent")
                    val bytes = metadataFile.takeIf { it.exists() }?.let { file ->
                        runCatching { file.readBytes().also { require(TorrentInfo.bdecode(it).infoHash().toString().equals(task.id, true)) { "缓存元数据哈希不匹配" } } }.getOrElse { file.delete(); null }
                    }
                    if (task.cancelled) return@withContext
                    if (bytes != null) {
                        val sourceTrackers = Regex("[?&]tr=([^&]+)").findAll(task.source).map {
                            java.net.URLDecoder.decode(it.groupValues[1], "UTF-8")
                        }.toList()
                        val sourceWebSeeds = if (task.source.startsWith("magnet:", true)) {
                            AddTorrentParams.parseMagnetUri(task.source).urlSeeds
                        } else emptyList()
                        engine.start(bytes, sourceTrackers + trackers, sourceWebSeeds)
                    } else {
                        val publicTrackers = if (task.source.startsWith("magnet:", true)) trackers else emptyList()
                        engine.start(context, Uri.parse(task.source), publicTrackers)
                    }
                }
                // Start DHT/trackers immediately. A blocked HTTP site must not delay them.
                val currentEngine = task.engine
                val metadataFallback = launch(Dispatchers.IO) {
                    delay(3000)
                    if (task.source.startsWith("magnet:", true) && task.id.length == 40 &&
                        !task.cancelled && !task.complete && task.payloadBytes == 0L) {
                        for (source in metadataSources(task)) {
                            if (!isActive || task.engine !== currentEngine || task.cancelled ||
                                task.complete || task.payloadBytes > 0L) break
                            val bytes = fetchMetadataFrom(source, task.id) ?: continue
                            val hasWebSeeds = Entry.bdecode(bytes).torrentWebSeeds().isNotEmpty()
                            // A previous match can be replacing the magnet handle. Wait
                            // briefly for its add-torrent notification before merging sources.
                            repeat(10) {
                                if (task.handle == null && task.engine === currentEngine && !task.cancelled) delay(100)
                            }
                            val handle = task.handle
                            if (handle != null) {
                                synchronized(task.nativeLock) {
                                    if (task.engine !== currentEngine || task.handle !== handle ||
                                        task.cancelled || !handle.isValid) return@synchronized
                                    val info = handle.torrentFile()
                                    if (info == null) {
                                        task.handle = null
                                        task.outgoingUtp = false
                                        task.transportRecoveryAt = System.currentTimeMillis()
                                        currentEngine?.supplyMetadata(handle, bytes)
                                    } else {
                                        currentEngine?.restoreMetadataSources(handle, bytes)
                                        cacheTorrentMetadata(task, info, handle)
                                    }
                                }
                            }
                            if (hasWebSeeds) break
                        }
                    }
                }
                val peerDiscovery = launch(Dispatchers.IO) {
                    // Magnets frequently reach their first peer through DHT, not a
                    // tracker. Query early instead of waiting five seconds for a
                    // silent payload window, then back off once a peer is connected.
                    delay(1500)
                    while (isActive && task.engine === currentEngine && !task.cancelled) {
                        if (!task.paused && !task.queued && !task.complete) {
                            val noPeer = task.peers + task.connectionCount == 0
                            val now = System.currentTimeMillis()
                            val stalled = now - task.lastPayloadAt > 5_000
                            val lowSupply = task.peers + task.connectionCount > 0 && task.payloadRate in 1 until 1024 &&
                                task.lowSupplySince > 0L && now - task.lowSupplySince >= 15_000
                            val missingReadPiece = TorrentReadAvailabilityPolicy.shouldRediscover(task.readState, now)
                            val waitingInBackground = task.download && task.viewers == 0 && noPeer &&
                                now - task.lastPayloadAt >= TaskLanePolicy.NO_DATA_WARNING_AFTER_MS
                            if (noPeer || stalled || lowSupply || missingReadPiece) {
                                task.handle?.takeIf { it.isValid }?.let { handle -> runCatching { currentEngine?.discoverPeers(handle) } }
                            }
                            delay(when {
                                waitingInBackground -> 60_000
                                noPeer || stalled || lowSupply || missingReadPiece -> 6_000
                                else -> 12_000
                            })
                        } else delay(10_000)
                    }
                }
                var ticks = 0
                var completionPersisted = false
                while (isActive && !task.cancelled && task.engine?.isRunning == true) {
                    delay(500)
                    val handle = task.handle ?: continue
                    if (ticks % 60 == 0 && !task.complete) withContext(Dispatchers.IO) {
                        synchronized(task.nativeLock) { runCatching { if (task.peers > 0) PeerPool.capture(context, task.id, handle) } }
                    }
                    val reconnectTicks = if (task.download && task.viewers == 0 && task.peers == 0 &&
                        System.currentTimeMillis() - task.lastPayloadAt >= TaskLanePolicy.NO_DATA_WARNING_AFTER_MS
                    ) 120 else 20
                    if (ticks % reconnectTicks == 0 && !task.paused && !task.queued &&
                        !task.complete && task.payloadRate < 1024) withContext(Dispatchers.IO) {
                        synchronized(task.nativeLock) { runCatching { PeerPool.reconnect(context, task.id, handle) } }
                    }
                    val snapshot = withContext(Dispatchers.IO) { synchronized(task.nativeLock) {
                        if (!handle.isValid) null else {
                            val info = handle.torrentFile()
                            val native = handle.status(TorrentHandle.QUERY_ACCURATE_DOWNLOAD_COUNTERS)
                            val progress = if (info != null) handle.fileProgress() else longArrayOf()
                            val rows = info?.files()?.let { f -> (0 until f.numFiles()).map { TaskFile(it, f.filePath(it), f.fileSize(it), progress.getOrElse(it) { 0L }) } } ?: emptyList()
                            if (info != null && task.files.isEmpty()) {
                                cacheTorrentMetadata(task, info, handle)
                            }
                            Triple(rows, native, File(handle.savePath()))
                        }
                    } }
                    if (snapshot == null) {
                        if (task.handle === handle) task.handle = null
                        delay(100)
                        continue
                    }
                    task.folder = snapshot.third
                    task.destination?.let { target ->
                        if (task.folder.canonicalPath == target.canonicalPath) {
                            task.moving = false; task.destination = null
                        } else if (!task.moving) {
                            target.mkdirs(); task.moving = true; handle.moveStorage(target.absolutePath)
                        }
                    }
                    if (snapshot.first.isNotEmpty() && task.files.isEmpty()) {
                        task.files = snapshot.first
                        if (task.metadataAt == 0L) task.metadataAt = System.currentTimeMillis()
                        if (task.selected.none { index -> index in task.files.indices }) {
                            task.selected = setOf((task.files.filter { it.video && it.index !in task.deletedFiles }.maxByOrNull { it.size } ?: task.files.filter { it.index !in task.deletedFiles }.maxBy { it.size }).index)
                        }
                        if (task.playingIndex < 0) task.playingIndex = task.files.filter { it.video }.sortedWith(
                            compareByDescending<TaskFile> { it.index in task.selected }.thenByDescending { it.done >= it.size }.thenByDescending { it.size }).firstOrNull()?.index ?: -1
                        applyPriorities(task)
                    } else task.files = snapshot.first
                    task.updateFileRates(android.os.SystemClock.elapsedRealtime(), task.files)
                    // The sequential window belongs to the demuxer's active read
                    // cursor (see prioritizeReadPosition). Rewinding it the moment
                    // the tail piece verifies pulled a trailing moov window back to
                    // piece 0, so the index stayed unread and playback never got a
                    // duration. applyPriorities below already keeps the window on
                    // lastSeekPiece, so no refill rewind is needed here.
                    if (task.streaming && task.sequentialStartupActive && !task.tailRefillPending && task.streamRangeStart >= 0) {
                        // AVI demuxers probe the tail before decoding frame 1. Keep the
                        // sequential startup window until a real frame is rendered.
                        if (task.renderedFrameAt > 0L) {
                            task.sequentialStartupActive = false
                            // 首帧已渲染：容器索引已读取，切回从当前播放位置到片尾的
                            // 顺序下载，保证后续线性播放流畅。
                            synchronized(task.nativeLock) {
                                if (handle.isValid) {
                                    val info = handle.torrentFile()
                                    val file = task.files.firstOrNull { it.index == task.playingIndex }
                                    if (info != null && file != null && info.pieceLength() > 0) {
                                        val offset = info.files().fileOffset(file.index)
                                        val first = (offset / info.pieceLength()).toInt()
                                        val last = ((offset + file.size - 1) / info.pieceLength()).toInt()
                                        val start = task.streamRangeStart.coerceIn(first, last)
                                        handle.setSequentialRange(start, last)
                                    }
                                    handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                                }
                            }
                        }
                    }
                    // Learn whether this container keeps its index at the tail (non
                    // faststart MP4). Reading the head runs off nativeLock and is
                    // throttled until a definitive answer is cached on the task.
                    if (task.streaming && task.renderedFrameAt == 0L && task.indexTailStart == INDEX_TAIL_UNPROBED &&
                        System.currentTimeMillis() - task.indexProbeAt >= 2_000L) {
                        task.indexProbeAt = System.currentTimeMillis()
                        val file = task.files.firstOrNull { it.index == task.playingIndex }
                        if (file != null) probeIndexLocation(task, handle, file)
                    }
                    // Deadlines are short-lived scheduling hints. While the first
                    // frame is still missing, keep re-stamping the mandatory index
                    // (head for most containers, tail for trailing-moov MP4 /
                    // MKV cues / AVI idx1) so a slow swarm cannot let a startup
                    // piece fall back behind the sequential order.
                    if (task.streaming && task.renderedFrameAt == 0L &&
                        System.currentTimeMillis() - task.tailIndexUrgeAt >= 1_500L) {
                        task.tailIndexUrgeAt = System.currentTimeMillis()
                        synchronized(task.nativeLock) {
                            if (handle.isValid) {
                                val info = handle.torrentFile()
                                val file = task.files.firstOrNull { it.index == task.playingIndex }
                                if (info != null && file != null) {
                                    promoteHeadIndex(task, handle, info, file)
                                    promoteTailIndex(task, handle, info, file)
                                }
                            }
                        }
                    }
                    task.done = task.files.filter { it.index in task.selected || (task.streaming && it.index == task.playingIndex) }.sumOf { it.done }
                    task.total = task.files.filter { it.index in task.selected || (task.streaming && it.index == task.playingIndex) }.sumOf { it.size }
                    task.complete = task.total > 0 && task.done >= task.total
                    task.peers = snapshot.second.numPeers(); task.rate = snapshot.second.downloadRate()
                    val previousPayloadBytes = task.payloadBytes
                    task.payloadRate = snapshot.second.downloadPayloadRate(); task.payloadBytes = snapshot.second.totalPayloadDownload()
                    task.seeds = snapshot.second.numSeeds(); task.connectionCount = snapshot.second.numConnections()
                    task.lowSupplySince = if (task.peers + task.connectionCount > 0 && task.payloadRate in 1 until 1024) {
                        task.lowSupplySince.takeIf { it > 0L } ?: System.currentTimeMillis()
                    } else 0L
                    if (task.complete) {
                        // libtorrent hashed every wanted piece: this is the only
                        // point where completion may be trusted and persisted.
                        task.verifiedComplete = true
                        // A completed cache is a local playback asset. Stop this torrent's
                        // announce/peer churn while keeping the session available for a
                        // later explicit request to download another selected file.
                        if (!task.completionPaused) runCatching { if (handle.isValid) handle.pause() }
                        task.completionPaused = true
                        task.peers = 0
                        task.connectionCount = 0
                        task.seeds = 0
                        task.payloadRate = 0
                    } else {
                        task.verifiedComplete = false
                        task.completionPaused = false
                    }
                    if (task.peers > 0 && task.peerAt == 0L) task.peerAt = System.currentTimeMillis()
                    if (task.done > 0 && task.verifiedPieceAt == 0L) task.verifiedPieceAt = System.currentTimeMillis()
                    val noDataAge = System.currentTimeMillis() - maxOf(task.startedAt, task.metadataAt, task.lastPayloadAt)
                    if (!task.complete && TaskLanePolicy.shouldFallbackToEd2k(
                            viewerCount = task.viewers, noProgressAgeMs = noDataAge) &&
                        !task.ed2kFallbackStarted) {
                        task.ed2kFallbackStarted = true
                        task.ed2kFallbackQuery = task.title
                        task.paused = true
                        task.status = "BT ?? 3 ?????????????????????"
                        task.engine?.pause()
                        LibraryStore.markUnplayable(context, task, task.status)
                    }
                    task.dhtNodes = task.engine?.dhtNodes ?: 0
                    task.downloadLimit = task.engine?.actualDownloadLimit ?: 0
                    task.uploadLimit = task.engine?.actualUploadLimit ?: 0
                    task.networkMessage = task.engine?.networkMessage.orEmpty()
                    if (task.payloadBytes > previousPayloadBytes) task.lastPayloadAt = System.currentTimeMillis()
                    // 有节点却连续 60 秒没有收到任何有效字节：做一次“强制加密重连”，
                    // 重新通告并重连已知节点，排除只接受加密握手的对端。
                    // 用 lastPayloadAt 判断（只在有效载荷真正增长时刷新），避免瞬时
                    // 速率抖动把计时反复清零。
                    if (task.peers > 0 && !task.paused && !task.queued && !task.complete &&
                        !task.encryptionBoostUsed &&
                        System.currentTimeMillis() - maxOf(task.lastPayloadAt, task.startedAt) > 60_000) {
                        task.encryptionBoostUsed = true
                        handle.forceReannounce(0, -1, TorrentHandle.IGNORE_MIN_INTERVAL)
                        handle.forceDHTAnnounce(); connectExplicitPeers(task, handle)
                        task.engine?.reconnectKnownPeers(handle)
                    }
                    if (!task.transportFallbackUsed && task.outgoingUtp && !task.paused && !task.queued && !task.complete &&
                        task.peers > 0 && System.currentTimeMillis() - maxOf(task.lastPayloadAt, task.peerAt) > 30_000) {
                        task.transportFallbackUsed = true; task.transportRecoveryAt = System.currentTimeMillis()
                        task.engine?.preferTcp(handle); task.outgoingUtp = false
                        connectExplicitPeers(task, handle)
                    }
                    if (!task.outgoingUtp && !task.paused && !task.queued && !task.complete && task.peers == 0 &&
                        System.currentTimeMillis() - task.transportRecoveryAt > 20_000) {
                        // Some mobile peers accept only uTP. Re-enable it only if
                        // TCP has failed to make a connection; keep useful TCP peers.
                        task.engine?.enableOutgoingUtp(); task.outgoingUtp = true
                        handle.forceDHTAnnounce(); connectExplicitPeers(task, handle)
                    }
                    val waitingInBackground = task.download && task.viewers == 0 &&
                        noDataAge >= TaskLanePolicy.NO_DATA_WARNING_AFTER_MS
                    val discoveryInterval = if (waitingInBackground) 60_000L else 15_000L
                    if (!task.paused && !task.queued && !task.complete && task.peers == 0) {
                        synchronized(task.nativeLock) {
                            val now = System.currentTimeMillis()
                            if (task.handle === handle && handle.isValid && now - task.lastDiscovery >= discoveryInterval) {
                                task.lastDiscovery = now
                                handle.forceReannounce()
                                handle.forceDHTAnnounce()
                                connectExplicitPeers(task, handle)
                                task.engine?.reconnectKnownPeers(handle)
                            }
                        }
                    }
                    task.status = when {
                        task.unplayableReason.isNotBlank() -> task.unplayableReason
                        task.paused -> "已暂停，已下载数据保留"
                        task.queued -> "排队等待下载"
                        task.complete -> "下载完成，已校验文件"
                        task.files.isEmpty() && System.currentTimeMillis() - task.startedAt > 45_000 ->
                            "尚未找到提供文件信息的节点；DHT ${task.dhtNodes} 节点，可查看网络诊断或返回"
                        task.files.isEmpty() -> "正在连接种子并读取文件列表…"
                        task.payloadRate >= 1024 -> "正在下载，可边下边播"
                        task.download && task.peers == 0 && noDataAge >= TaskLanePolicy.NO_DATA_WARNING_AFTER_MS ->
                            "等待可用资源，下载任务会继续重试"
                        task.peers == 0 && task.done == 0L && System.currentTimeMillis() - task.startedAt > 90_000 ->
                            "未发现任何可用节点（DHT ${task.dhtNodes} 个），该资源可能已无人做种；建议更换资源"
                        task.peers == 0 -> "尚无可连接资源节点，正在重新发现；应用未限速"
                        else ->
                            if (task.encryptionBoostUsed) "已连接 ${task.peers} 节点但 60 秒无有效数据；已强制加密重连，可查看网络诊断"
                            else "已连接 ${task.peers} 节点，但有效数据供给较低；可查看网络诊断"
                    }
                    val completionJustReached = task.complete && !completionPersisted
                    if (!task.complete) completionPersisted = false
                    if (completionJustReached) completionPersisted = true
                    // Keep progress visible without rewriting the full task/library JSON
                    // on every 500 ms loop iteration.
                    if (ticks % 5 == 0 || completionJustReached) {
                        StoredVideos.sync(context, task)
                        if (task.download && task.unplayableReason.isBlank()) {
                            LibraryStore.updateDownload(context, task.title, task.source, task.status, task.done, task.total)
                        }
                    }
                    if (ticks % 4 == 0) schedule()
                    if (ticks++ % 20 == 0 || completionJustReached) persist()
                    if (task.complete && task.viewers == 0) break
                }
                metadataFallback.cancel(); peerDiscovery.cancel()
            } catch (error: Exception) {
                android.util.Log.e("TorrentTasks", "Torrent task ${task.id} failed", error)
                if (error !is CancellationException) { task.status = "任务失败：${error.localizedMessage}"; task.paused = true; persist() }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { closeEngine(task) }
            }
        }
    }

    private fun startEd2k(task: TorrentTask) {
        task.job = scope.launch {
            try {
                val link = requireNotNull(Ed2kLink.parse(task.source))
                withContext(Dispatchers.IO) { Ed2kDownloadBackend.initialize(context) }
                task.unplayableReason = ""
                task.selected = setOf(0)
                task.playingIndex = 0
                task.total = link.size
                var ticks = 0
                Ed2kDownloadBackend.download(
                    link = link,
                    outputDirectory = task.folder,
                    shouldContinue = { isActive && !task.cancelled && !task.stopping && !task.clearing }
                ) { sample ->
                    task.done = sample.downloadedBytes.coerceIn(0L, link.size)
                    task.total = link.size
                    task.rate = sample.downloadRate
                    task.payloadRate = task.rate
                    task.peers = sample.peers
                    task.complete = sample.complete
                    task.verifiedComplete = sample.complete
                    task.files = listOf(TaskFile(0, link.name, link.size, if (sample.complete) link.size else task.done))
                    task.updateFileRates(android.os.SystemClock.elapsedRealtime(), task.files)
                    task.status = when {
                        task.complete -> "下载完成，文件已校验"
                        task.paused -> "已暂停，已下载数据已保留"
                        task.queued -> "排队等待下载"
                        task.payloadRate > 0 -> "正在下载，可边下边播"
                        task.peers > 0 -> "已连接电驴节点，等待资源数据"
                        else -> "正在电驴网络查找资源"
                    }
                    if (task.complete) task.lastPayloadAt = System.currentTimeMillis()
                    if (ticks++ % 4 == 0 || sample.complete) {
                        StoredVideos.sync(context, task)
                        if (task.download) LibraryStore.updateDownload(context, task.title, task.source, task.status, task.done, task.total)
                        persist()
                    }
                }
            } catch (error: Exception) {
                if (!task.cancelled && !task.stopping && !task.clearing) {
                    task.paused = true
                    task.status = "电驴任务失败：${error.localizedMessage ?: error.javaClass.simpleName}"
                    task.unplayableReason = task.status
                    persist()
                }
            } finally {
                schedule()
            }
        }
    }
    private fun recordHistory(task: TorrentTask, kind: String) {
        HistoryStore.record(context,kind,HistoryEntry(task.title,task.source,System.currentTimeMillis(),task.status,done=task.done,size=task.total))
    }
    fun retainCache(task: TorrentTask): Boolean {
        if (!task.retainedCache && !task.download && tasks.values.count {
                it.retainedCache && !it.download && !it.complete && !it.clearing && it.unplayableReason.isBlank()
            } >= MagnetSettingsStore.maxCaches(context)) return false
        task.retainedCache = true
        recordHistory(task,"下载")
        StoredVideos.sync(context, task)
        if (task.paused || task.cancelled) resume(task)
        persist()
        return true
    }

    fun retainAutoCache(task: TorrentTask): Boolean {
        if (task.download || task.clearing || task.stopping) return task.download
        task.retainedCache = true
        StoredVideos.sync(context, task)
        persist()
        return true
    }

    fun unretainCache(task: TorrentTask) {
        if (task.download) return
        task.retainedCache = false
        LibraryStore.removeTaskCaches(context, task.id)
        persist()
    }

    fun retryUnplayable(c: Context, task: TorrentTask) {
        task.unplayableReason = ""
        task.lastPayloadAt = System.currentTimeMillis()
        task.paused = false
        task.cancelled = false
        task.queued = true
        task.status = "正在重新发现资源节点…"
        LibraryStore.clearUnplayable(c, task)
        persist()
        val service = Intent(c, DownloadService::class.java)
        if (android.os.Build.VERSION.SDK_INT >= 26) c.startForegroundService(service) else c.startService(service)
        schedule()
    }
    fun releaseOtherTemporaryTasks(keep: TorrentTask) {
        // The previous Activity may still be stopping during the new onCreate.
        scope.launch {
            delay(1200)
            tasks.values.filter { it !== keep && !it.download && !it.retainedCache && it.viewers == 0 && !it.stopping }.toList().forEach { cancel(it, true) }
        }
    }
    fun switchStreamFile(task: TorrentTask, index: Int) {
        val previous = task.files.firstOrNull { it.index == task.playingIndex }
        if (previous == null || previous.index == index || task.download || task.retainedCache) {
            playFile(task, index)
            return
        }
        // Stop the native disk writer before deleting temporary bytes. Never unlink
        // an active libtorrent file while a decoder or its disk cache uses it.
        task.moving = true
        task.handle = null
        task.job?.cancel()
        scope.launch {
            try {
            task.job?.join()
            withContext(Dispatchers.IO) {
                closeEngine(task)
                val file = File(task.folder, previous.path).canonicalFile
                require(file.path.startsWith(task.folder.canonicalPath + File.separator))
                require(!file.exists() || file.delete()) { "无法释放上个视频的临时缓存" }
            }
            // Keep the file list and every other chosen file intact: switching playback
            // may only add this file to the wanted set, never drop the user's other files.
            task.selected = task.selected + index; task.playingIndex = index
            task.complete = allWantedFilesPresent(task)
            task.streaming = true; task.moving = false
            task.paused = false; task.queued = true; task.job = null
            schedule()
            } catch (error: Exception) {
                task.moving = false; task.paused = true
                task.status = "切换失败：${error.localizedMessage}，可以返回或重试"
                persist()
            }
        }
    }
    fun retryDiscovery(task: TorrentTask) {
        if (task.unplayableReason.isNotBlank()) {
            retryUnplayable(context, task)
            return
        }
        task.lastDiscovery = 0
        task.lastPayloadAt = System.currentTimeMillis()
        task.handle?.let { handle ->
            if (handle.isValid) {
                connectExplicitPeers(task, handle)
                handle.forceReannounce(0, -1, TorrentHandle.IGNORE_MIN_INTERVAL)
                handle.forceDHTAnnounce()
            }
        }
        if (task.paused || task.queued || task.engine == null) resume(task)
        task.status = "正在重新发现资源节点；可返回，不会阻塞界面"
    }
    fun select(task: TorrentTask, selected: Set<Int>) {
        val validSelection = selected.filter { index -> index !in task.deletedFiles && task.files.any { it.index == index } }.toSet()
        val change = TorrentFileManagementPolicy.selectionRequest(
            isDownloading = isDownloading(task),
            committed = task.selected,
            requested = validSelection
        )
        task.pendingFileSelection = change.pending
        if (change.pending != null) {
            persist()
            return
        }
        applyFileSelection(task, change.committed)
    }

    private fun applyFileSelection(task: TorrentTask, selected: Set<Int>) {
        task.selected = selected
        task.complete = allWantedFilesPresent(task)
        if (task.selected.isEmpty() && !task.streaming) {
            // Zero wanted bytes makes libtorrent announce itself as a seed and
            // disconnect the real seed. Pause instead, keeping native priorities.
            task.selectionPaused = !task.paused
            task.paused = true
            task.engine?.pause()
            task.status = "未选择文件，任务已暂停"
        } else {
            applyPriorities(task)
            if (!task.complete && !task.paused && !task.queued) resumeEngine(task)
            if (task.selectionPaused) {
                task.selectionPaused = false
                resume(task)
            }
        }
        persist()
    }

    fun applyPendingFileSelection(task: TorrentTask) {
        val selected = task.pendingFileSelection ?: return
        task.pendingFileSelection = null
        task.selected = selected
        task.complete = allWantedFilesPresent(task)
        if (selected.isEmpty() && !task.streaming) {
            task.selectionPaused = !task.paused
            task.paused = true
            task.engine?.pause()
            task.status = "未选择文件，任务已暂停"
            persist()
            return
        }
        if (task.download) download(task) else applyFileSelection(task, selected)
    }

    /**
     * Explicit row action: add one file to this torrent's wanted set.
     * Files are independent: never drop another file the user already chose.
     */
    fun downloadFile(task: TorrentTask, index: Int) {
        if (index in task.deletedFiles || task.files.none { it.index == index }) return
        task.pendingFileSelection = null
        task.selected = task.selected + index
        task.complete = allWantedFilesPresent(task)
        if (task.download && !task.paused && !task.queued && !task.stopping && !task.clearing && task.engine != null) {
            applyPriorities(task)
            persist()
        } else download(task)
    }

    /** Explicit row action: remove one file from the active wanted set. */
    fun stopFileDownload(task: TorrentTask, index: Int) {
        if (index !in task.selected) return
        val remaining = task.selected - index
        task.pendingFileSelection = null
        task.selected = remaining
        task.complete = allWantedFilesPresent(task)
        if (remaining.isEmpty() && !task.streaming) {
            task.paused = true
            task.engine?.pause()
            task.status = "未选择文件，任务已暂停"
        } else applyPriorities(task)
        persist()
    }

    /** Remove a file from the task without deleting its local bytes. */
    fun deselectFiles(task: TorrentTask, indices: Set<Int>) {
        task.pendingFileSelection = null
        task.selected = task.selected - indices
        task.complete = allWantedFilesPresent(task)
        task.retainedCache = task.files.any { it.index in task.selected && it.index !in task.deletedFiles && it.done > 0L }
        if (task.selected.isEmpty() && !task.streaming) {
            task.paused = true
            task.engine?.pause()
        } else applyPriorities(task)
        persist()
    }
    fun playLocalFile(task: TorrentTask, index: Int) {
        if (index in task.deletedFiles) return
        task.playbackFailed = false; task.playingIndex = index; task.streaming = false; task.playbackFromLocalFile = true
        task.selectionPaused = false; task.lastUsed = System.currentTimeMillis()
        task.files.firstOrNull { it.index == index }?.let { file ->
            if (StoredVideos.verifiedLocalFile(task, file) != null) {
                task.complete = allWantedFilesPresent(task)
                if (task.complete) task.engine?.pause()
            }
        }
        persist()
    }
    fun playFile(task: TorrentTask, index: Int) {
        if (index in task.deletedFiles) return
        task.clearReadState()
        // All play entry points converge here. If the requested file is already
        // fully present and verified on disk, never turn replay into a fresh BT
        // stream or announce peers again.
        task.files.firstOrNull { it.index == index }?.let { file ->
            if (StoredVideos.verifiedLocalFile(task, file) != null) {
                playLocalFile(task, index)
                return
            }
        }
        task.playbackFromLocalFile = false
        task.handle?.let { handle -> synchronized(task.nativeLock) { if (handle.isValid) handle.clearPieceDeadlines() } }
        // Decoder preparation or retry must not erase an explicit multi-file selection.
        // Temporary file switches set their own selection in switchStreamFile.
        task.selected = PlaybackSelectionPolicy.selectedFilesAfterRequest(
            index = index,
            download = task.download,
            retainedCache = task.retainedCache,
            selectedFiles = task.selected
        )
        task.streaming = true; task.playbackFailed = false; task.playingIndex = index; task.complete = allWantedFilesPresent(task); task.lastUsed = System.currentTimeMillis()
        // A new playing file has its own layout; re-probe where its index lives.
        task.indexTailStart = INDEX_TAIL_UNPROBED
        task.indexHeadEnd = -1L
        task.indexProbeAt = 0L
        if (!task.complete && !task.paused && !task.queued) resumeEngine(task)
        task.tailRefillPending = false
        task.sequentialStartupActive = true
        applyPriorities(task)
        if (task.selectionPaused) { task.selectionPaused = false; resume(task) }
        persist()
    }
    fun verifiedRanges(task: TorrentTask, file: TaskFile): List<CacheRange> = runCatching {
        Ed2kLink.parse(task.source)?.let { link ->
            return@runCatching Ed2kDownloadBackend.verifiedRanges(link, file.size)
                .map { CacheRange(it.first, it.last + 1L) }
        }
        synchronized(task.nativeLock) {
            val handle = task.handle?.takeIf { it.isValid } ?: return@runCatching emptyList()
            val info = handle.torrentFile() ?: return@runCatching emptyList()
            val pieceLength = info.pieceLength()
            val bits = handle.status(TorrentHandle.QUERY_PIECES).pieces()
            CacheCoverage.fileRanges(info.files().fileOffset(file.index), file.size, pieceLength) { piece ->
                piece in 0 until bits.size() && bits.getBit(piece)
            }
        }
    }.getOrDefault(emptyList())

    fun prioritizeSeek(task: TorrentTask, positionMs: Long, durationMs: Long): Boolean {
        if (durationMs <= 0 || positionMs < 0) return false
        val file = task.files.firstOrNull { it.index == task.playingIndex } ?: return false
        val handle = task.handle ?: return false
        synchronized(task.nativeLock) {
            if (!handle.isValid) return false
            val info = handle.torrentFile() ?: return false
            val fileOffset = info.files().fileOffset(file.index)
            val first = (fileOffset / info.pieceLength()).toInt()
            val last = ((fileOffset + file.size - 1) / info.pieceLength()).toInt()
            val bytePosition = fileOffset + (file.size.toDouble() * (positionMs.toDouble() / durationMs).coerceIn(0.0, 1.0)).toLong()
            val wantedPiece = (bytePosition / info.pieceLength()).toInt().coerceIn(first, last)
            task.lastSeekPositionMs = positionMs
            task.lastSeekPiece = wantedPiece
            task.streamRangeStart = wantedPiece
            task.streamRangeEnd = last
            task.sequentialStartupActive = false
            task.tailRefillPending = wantedPiece > first
            handle.clearPieceDeadlines()
            if (!handle.havePiece(wantedPiece)) handle.piecePriority(wantedPiece, Priority.TOP_PRIORITY)
            handle.setSequentialRange(wantedPiece, last)
            handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            // This ratio is an estimate. Keep a tiny neighboring window urgent
            // until the demuxer reports the exact byte offset.
            CachePlaybackPolicy.seekCandidatePieces(wantedPiece, first, last).forEach { candidate ->
                if (!handle.havePiece(candidate)) {
                    val distance = kotlin.math.abs(candidate - wantedPiece)
                    handle.setPieceDeadline(candidate, if (distance == 0) 0 else 750 * distance)
                }
            }
        }
        task.status = "正在优先下载当前播放位置至片尾"
        persist()
        return true
    }

    /** Apply seek scheduling from the exact torrent-wide byte offset requested by the demuxer. */
    fun prioritizeReadPosition(task: TorrentTask, absoluteOffset: Long): Boolean = synchronized(task.nativeLock) {
        val handle = task.handle?.takeIf { it.isValid } ?: return@synchronized false
        val info = handle.torrentFile() ?: return@synchronized false
        val file = task.files.firstOrNull { it.index == task.playingIndex } ?: return@synchronized false
        val pieceLength = info.pieceLength().toLong().takeIf { it > 0L } ?: return@synchronized false
        val fileStart = info.files().fileOffset(file.index)
        val firstPiece = (fileStart / pieceLength).toInt()
        val lastPiece = ((fileStart + file.size - 1L) / pieceLength).toInt()
        val requestedPiece = CachePlaybackPolicy.readPieceAt(absoluteOffset, fileStart, file.size, pieceLength)
            ?: return@synchronized false
        task.lastSeekPiece = requestedPiece
        task.streamRangeStart = requestedPiece
        task.streamRangeEnd = lastPiece
        task.sequentialStartupActive = false
        task.tailRefillPending = requestedPiece > firstPiece
        // The demuxer gives the actual byte offset. Drop stale seek deadlines
        // from the time estimate before promoting this exact piece.
        handle.clearPieceDeadlines()
        // Move the sequential window onto the exact piece the demuxer is blocked
        // on, startup included. Piece priorities and deadlines are only hints; the
        // dispatch loop of a swarm that is already downloading in order keeps
        // consuming pieces head-to-tail and starves a trailing moov at ~99%.
        // Jumping the window here makes the picker request this piece next, so a
        // moov-at-end MP4 can be probed and played before the file is complete.
        // A later read at the head (sample 0) moves the window back.
        handle.setSequentialRange(requestedPiece, lastPiece)
        handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
        if (!handle.havePiece(requestedPiece)) {
            handle.piecePriority(requestedPiece, Priority.TOP_PRIORITY)
            handle.setPieceDeadline(requestedPiece, 0)
        }
        // clearPieceDeadlines() above also dropped the trailing index deadline.
        // Restore it so an interleaved head read (or a demuxer probe) cannot
        // starve the moov/cues/AVI tail and leave the player without a duration.
        promoteTailIndex(task, handle, info, file)
        true
    }
    private fun allWantedFilesPresent(task: TorrentTask): Boolean = StoredDataPolicy.hasCompleteData(
        task.files.map { file ->
            StoredFileRequirement(
                path = file.path,
                size = file.size,
                downloaded = file.done,
                selected = file.index in task.selected,
                currentPlayback = task.streaming && file.index == task.playingIndex
            )
        },
        listOfNotNull(task.folder, task.destination)
    )

    /** True only when every selected file is present on disk at its complete declared size. */
    fun hasCompleteStoredData(task: TorrentTask): Boolean = allWantedFilesPresent(task)

    /**
     * Re-applies startup priorities while the first frame is still missing.
     * Piece deadlines expire after a few seconds, so a player blocked on the
     * container index (moov/cues/AVI tail) needs them refreshed periodically.
     */
    fun urgeStartup(task: TorrentTask) {
        if (!task.streaming || task.renderedFrameAt > 0L) return
        applyPriorities(task)
    }

    /** Reissue a stalled read without pausing the user's stream task. */
    fun recoverBlockedRead(task: TorrentTask, piece: Int, block: Int) {
        val now = System.currentTimeMillis()
        task.readWaitTimeoutAt = now
        task.readWaitTimeoutPiece = piece
        task.readWaitTimeoutBlock = block
        synchronized(task.nativeLock) {
            val handle = task.handle?.takeIf { it.isValid } ?: return
            if (handle.havePiece(piece)) return
            // Cycle the deadline so libtorrent drops the stale time-critical
            // entry and re-picks a fresh peer for this piece. Without this a dead
            // peer that grabbed every block of the piece keeps the sequential
            // picker moving past it, which is exactly the "80% downloaded but
            // playback still stalls" symptom.
            handle.resetPieceDeadline(piece)
            handle.piecePriority(piece, Priority.TOP_PRIORITY)
            handle.setPieceDeadline(piece, 0)
            val peersWithPiece = runCatching { handle.pieceAvailability().getOrNull(piece) }.getOrNull() ?: -1
            if (peersWithPiece > 0) {
                task.status = "\u5206\u7247 $piece \u5df2\u6709 $peersWithPiece \u4e2a\u8282\u70b9\u63d0\u4f9b\uff0c\u7b49\u5f85 block $block \u4e0b\u8f7d\u4e0e\u6821\u9a8c"
                return
            }
            if (now - task.lastDiscovery < 15_000L || !task.shouldRediscoverReadSource(piece, block, now)) {
                task.status = "\u5206\u7247 $piece \u6682\u65e0\u53ef\u7528\u8282\u70b9\uff0c\u5df2\u6309\u9000\u907f\u65f6\u95f4\u7b49\u5f85\u4e0b\u6b21\u53d1\u73b0"
                return
            }
            task.lastDiscovery = now
            handle.forceReannounce(0, -1, TorrentHandle.IGNORE_MIN_INTERVAL)
            handle.forceDHTAnnounce()
            runCatching { PeerPool.reconnect(context, task.id, handle) }
        }
        task.status = "\u6b63\u5728\u91cd\u65b0\u53d1\u73b0\u5206\u7247 $piece \u7684\u8282\u70b9\uff08block $block\uff09"
    }

    /**
     * Read the first bytes of the playing file from disk to learn where the
     * container index lives. Runs off nativeLock and is throttled by the caller;
     * a definitive answer is cached on the task so the file is not read again.
     */
    private fun probeIndexLocation(task: TorrentTask, handle: TorrentHandle, file: TaskFile) {
        if (task.indexTailStart != INDEX_TAIL_UNPROBED) return
        // Prefer the path libtorrent is actually writing; a storage move can make
        // task.folder lag behind handle.savePath(), and probing a stale path would
        // never detect the tail index, leaving the timeline without a duration.
        val disk = File(handle.savePath(), file.path).takeIf { it.isFile } ?: File(task.folder, file.path)
        if (!disk.isFile || disk.length() < 8L) return
        val head = ByteArray(TAIL_PROBE_BYTES)
        val read = runCatching { java.io.FileInputStream(disk).use { it.read(head) } }.getOrDefault(0)
        if (read <= 0) return
        val probe = CachePlaybackPolicy.probeIndexLocation(head, read, file.size)
        when (probe.location) {
            CachePlaybackPolicy.IndexLocation.UNKNOWN -> Unit // retry next tick
            CachePlaybackPolicy.IndexLocation.HEAD -> {
                task.indexTailStart = INDEX_TAIL_HEAD
                task.indexHeadEnd = probe.headEnd
            }
            CachePlaybackPolicy.IndexLocation.OTHER -> {
                task.indexTailStart = INDEX_TAIL_OTHER
                task.indexHeadEnd = -1L
            }
            CachePlaybackPolicy.IndexLocation.TAIL -> {
                task.indexTailStart = probe.tailStart
                task.indexHeadEnd = -1L
            }
        }
    }

    /**
     * Promote the mandatory index that sits at the head of the file. Every
     * container needs its head before the demuxer can decode: faststart MP4
     * `moov`, Matroska Info/Tracks, AVI headers, FLV tags, MPEG-TS, ASF. When
     * the probe pinned a faststart `moov` we cover exactly that atom; otherwise
     * a generous head window is used so scattered 80%-complete files fill the
     * startup gaps first. Must hold nativeLock.
     */
    private fun promoteHeadIndex(task: TorrentTask, handle: TorrentHandle, info: TorrentInfo, file: TaskFile) {
        if (task.renderedFrameAt > 0L || file.size <= 0L) return
        val pieceLength = info.pieceLength().toLong()
        if (pieceLength <= 0L) return
        val fileStart = info.files().fileOffset(file.index)
        val fileEnd = fileStart + file.size
        val firstPiece = (fileStart / pieceLength).toInt()
        val lastPiece = ((fileEnd - 1L) / pieceLength).toInt()
        val detected = task.indexTailStart
        val headEnd = when {
            // Faststart: the demuxer reads the whole moov at the head first.
            detected == INDEX_TAIL_HEAD && task.indexHeadEnd > 0L -> fileStart + task.indexHeadEnd
            // Trailing moov: only the leading ftyp/mdat header is needed up front;
            // the tail region is where the index actually lives.
            detected >= 0L -> fileStart + HEAD_MINIMUM_EXTENT
            // Matroska/AVI/unknown: cover a generous head window (Info, tracks).
            else -> fileStart + HEAD_FALLBACK_WINDOW
        }.coerceIn(fileStart, fileEnd)
        val endPiece = ((headEnd - 1L).coerceAtLeast(fileStart) / pieceLength).toInt()
            .coerceAtMost(firstPiece + HEAD_MAX_PIECES - 1)
            .coerceIn(firstPiece, lastPiece)
        for (piece in firstPiece..endPiece) {
            if (!handle.havePiece(piece)) {
                handle.piecePriority(piece, Priority.TOP_PRIORITY)
                // The head index gates the very first frame, so keep it time-critical.
                handle.setPieceDeadline(piece, 0)
            }
        }
    }

    /**
     * Promote the container index stored at the tail (MP4 moov after mdat,
     * Matroska cues, AVI idx1). A plain head-to-tail sequential pass only reaches
     * them near 100%, so stamping short deadlines makes them arrive during
     * startup. Containers whose index lives at the head are skipped here. Must
     * hold nativeLock.
     */
    private fun promoteTailIndex(task: TorrentTask, handle: TorrentHandle, info: TorrentInfo, file: TaskFile) {
        if (task.renderedFrameAt > 0L || file.size <= 0L) return
        val pieceLength = info.pieceLength().toLong()
        if (pieceLength <= 0L) return
        val detected = task.indexTailStart
        // Index lives at the head, or the head is not readable yet: nothing useful
        // to fetch from the tail (avoid wasting bandwidth on streams without one).
        if (detected == INDEX_TAIL_HEAD || detected == INDEX_TAIL_UNPROBED) return
        val fileStart = info.files().fileOffset(file.index)
        val fileEnd = fileStart + file.size
        val firstPiece = (fileStart / pieceLength).toInt()
        val lastPiece = ((fileEnd - 1L) / pieceLength).toInt()
        val exact = detected >= 0L
        val pieces: List<Int> = if (exact) {
            // We know exactly where moov begins: prioritize the whole region from
            // its header forward (the demuxer reads it top-down), capped so a
            // pathological atom cannot flood the scheduler.
            val startPiece = ((fileStart + detected) / pieceLength).toInt().coerceIn(firstPiece, lastPiece)
            val endPiece = (startPiece + TAIL_MAX_PIECES - 1).coerceAtMost(lastPiece)
            (startPiece..endPiece).toList()
        } else {
            // Matroska/AVI: take a generous window from the end for cues/idx1.
            CachePlaybackPolicy.tailIndexPieces(firstPiece, lastPiece, pieceLength, TAIL_FALLBACK_WINDOW, 32)
        }
        pieces.forEachIndexed { index, piece ->
            if (!handle.havePiece(piece)) {
                handle.piecePriority(piece, Priority.TOP_PRIORITY)
                // A pinned moov is mandatory to decode at all, so keep it tight;
                // cues/idx1 stay nearly as urgent because seeking needs them too.
                val deadline = (index * 100).coerceAtMost(if (exact) 6_000 else 4_000)
                handle.setPieceDeadline(piece, deadline)
            }
        }
    }

    private fun applyPriorities(task: TorrentTask, refreshFilePriorities: Boolean = true) {
        val handle = task.handle ?: return
        synchronized(task.nativeLock) {
            if (!handle.isValid || task.files.isEmpty() || (task.selected.isEmpty() && !task.streaming)) return
            if (refreshFilePriorities) {
                val priorities = Array((task.files.maxOfOrNull { it.index } ?: -1) + 1) { index ->
                    val wanted = index in task.selected || (task.streaming && index == task.playingIndex)
                    if (index !in task.deletedFiles && wanted) Priority.DEFAULT else Priority.IGNORE
                }
                if (!handle.filePriorities().contentEquals(priorities)) handle.prioritizeFiles(priorities)
            }
            val info = handle.torrentFile() ?: return
            val playingFile = task.files.firstOrNull { it.index == task.playingIndex }
            if (!task.streaming) {
                if (task.download) {
                    // Explicit downloads advance as one contiguous head-to-tail pass
                    // instead of rarest-first. That is what lets a partially
                    // downloaded file be opened and played without waiting for the
                    // whole torrent, and keeps the tail container index arriving
                    // early. Playback later reuses the same sequential layout.
                    val selectedFiles = task.files.filter {
                        it.index in task.selected && it.index !in task.deletedFiles && it.size > 0L
                    }
                    val pieceLength = info.pieceLength().toLong()
                    if (pieceLength > 0L && selectedFiles.isNotEmpty()) {
                        val files = info.files()
                        val startBytes = selectedFiles.minOf { files.fileOffset(it.index) }
                        val endBytes = selectedFiles.maxOf { files.fileOffset(it.index) + it.size }
                        val first = (startBytes / pieceLength).toInt()
                        val last = ((endBytes - 1L) / pieceLength).toInt().coerceAtLeast(first)
                        handle.setSequentialRange(first, last)
                        handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
                        for (file in selectedFiles) {
                            if (!file.video) continue
                            val offset = files.fileOffset(file.index)
                            val fileFirst = (offset / pieceLength).toInt()
                            val fileLast = ((offset + file.size - 1) / pieceLength).toInt()
                            CachePlaybackPolicy.outerPieces(fileFirst, fileLast, file.size, pieceLength)
                                .forEach { piece ->
                                    if (!handle.havePiece(piece)) handle.piecePriority(piece, Priority.TOP_PRIORITY)
                                }
                        }
                    }
                    if (playingFile != null && playingFile in selectedFiles) {
                        promoteTailIndex(task, handle, info, playingFile)
                    }
                }
                return
            }
            val file = playingFile ?: return
            val offset = info.files().fileOffset(file.index)
            val first = (offset / info.pieceLength()).toInt()
            val last = ((offset + file.size - 1) / info.pieceLength()).toInt()
            val preserveReadCursor = !task.sequentialStartupActive
            val rangeStart = CachePlaybackPolicy.startupRangeStart(first, last, task.streamRangeStart, preserveReadCursor)
            task.streamRangeStart = rangeStart
            task.streamRangeEnd = last
            if (!preserveReadCursor) task.sequentialStartupActive = true
            // Keep the sequential window anchored to the demuxer's active read
            // cursor for both startup and steady state. On startup a trailing
            // moov/cues/idx1 is reached by moving this window onto the requested
            // piece (see prioritizeReadPosition). Rewinding or switching the flag
            // off here would drop the picker back to a head-to-tail pass that only
            // reaches the index at ~100%, so playback would need the whole file.
            handle.setSequentialRange(rangeStart, last)
            handle.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD)
            val urgentPiece = if (preserveReadCursor) task.lastSeekPiece.takeIf { it in rangeStart..last } ?: rangeStart else first
            if (!handle.havePiece(urgentPiece)) {
                handle.piecePriority(urgentPiece, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(urgentPiece, 0)
            }
            // Whatever the container, the head carries structure the demuxer must
            // read before frame 1; raise its index region to top priority.
            promoteHeadIndex(task, handle, info, file)
            // A trailing container index (moov/cues/AVI index) must arrive early
            // so the demuxer can publish a duration and seek map; keep its
            // deadline stamped independently of the head read window.
            promoteTailIndex(task, handle, info, file)
        }
    }
    fun download(task: TorrentTask) {
        task.pendingFileSelection = null
        clearDeletedMarker(task.id)
        recordHistory(task,"下载")
        if (task.downloadCreatedAt <= 0L) task.downloadCreatedAt = System.currentTimeMillis()
        task.download = true; task.retainedCache = true
        val target = MagnetStoragePaths.taskFolder(context, true, task.id)
        task.destination = target
        if (task.folder.canonicalPath != target.canonicalPath && task.handle != null) {
            task.moving = true
            task.handle?.moveStorage(target.absolutePath)
        }
        if (task.folder.canonicalPath == target.canonicalPath) task.destination = null
        task.paused = false; task.cancelled = false; task.complete = allWantedFilesPresent(task)
        LibraryStore.updateDownload(context, task.title, task.source, "正在下载所选文件", task.done, task.total)
        resume(task); persist()
    }
    /** Stop network transfer while retaining verified downloaded bytes for playback. */
    fun stopDownload(task: TorrentTask) {
        if (task.stopping || task.clearing || task.moving) return
        task.download = false
        task.cancelled = false
        task.destination = null
        task.retainedCache = task.files.any { it.index in task.selected && it.index !in task.deletedFiles && it.done > 0L }
        task.paused = !task.streaming
        task.queued = false
        if (task.paused) {
            task.engine?.pause()
            Ed2kLink.parse(task.source)?.let { runCatching { Ed2kDownloadBackend.pause(it) } }
        }
        task.completionPaused = task.complete
        task.status = if (task.streaming) "下载已停止，当前播放继续" else if (task.retainedCache) "下载已停止，已取得的数据保留" else "下载已停止"
        LibraryStore.updateDownload(context, task.title, task.source, task.status, task.done, task.total)
        if (task.retainedCache) StoredVideos.sync(context, task)
        persist()
        schedule()
    }
    fun pause(task: TorrentTask) {
        task.paused = true
        pauseTransfer(task)
        task.status = "已暂停，已下载数据保留"
        persist()
        schedule()
    }
    private fun pauseTransfer(task: TorrentTask) {
        task.engine?.pause()
        Ed2kLink.parse(task.source)?.let { link -> runCatching { Ed2kDownloadBackend.pause(link) } }
    }
    private fun resumeEngine(task: TorrentTask) {
        if (task.stopping || task.clearing || task.moving) return
        task.completionPaused = false
        task.lastPayloadAt = System.currentTimeMillis()
        Ed2kLink.parse(task.source)?.let { link -> runCatching { Ed2kDownloadBackend.resume(link) } }
        task.engine?.resume()
        task.handle?.let { handle ->
            handle.resume()
            handle.forceReannounce(0, -1, TorrentHandle.IGNORE_MIN_INTERVAL)
            handle.forceDHTAnnounce()
        }
        applyPriorities(task)
    }
    fun resume(task: TorrentTask) {
        // A complete, verified file is a local playback asset. Do not start a
        // foreground service or wake libtorrent merely because playback reopened.
        if (!task.complete) task.complete = allWantedFilesPresent(task)
        if (task.complete && allWantedFilesPresent(task)) {
            task.cancelled = false; task.paused = false; task.queued = false
            task.completionPaused = true
            task.engine?.pause()
            task.status = "下载完成，使用本地文件"
            persist()
            return
        }
        if (!serviceRunning) {
            val service = Intent(context, DownloadService::class.java)
            if (android.os.Build.VERSION.SDK_INT >= 26) context.startForegroundService(service) else context.startService(service)
        }
        if (task.clearing) return
        task.cancelled = false; task.paused = false

        if (task.stopping || task.moving) { task.queued = true; persist(); return }
        val active = TaskLanePolicy.activeCount(tasks.values.filter { it !== task }, task.download)
        val limit = if (task.download) SettingsStore.maxDownloads(context) else MagnetSettingsStore.maxCaches(context)
        task.queued = !task.complete && active >= limit
        if (task.queued) pauseTransfer(task)
        if (!task.queued && !task.complete) resumeEngine(task)
        schedule(); persist()
    }
    fun deleteFiles(task: TorrentTask, indices: Set<Int>) {
        if (task.stopping || task.clearing || task.viewers > 0) return
        val deleting = indices - task.deletedFiles - task.deletingFiles
        if (deleting.isEmpty()) return
        val wasPaused = task.paused
        val files = task.files.filter { it.index in deleting }
        task.deletingFiles = task.deletingFiles + deleting
        LibraryStore.removeFileReferences(context, task.id, deleting)
        task.status = "正在删除所选文件…"
        task.paused = true; task.stopping = true; task.handle = null
        task.job?.cancel()
        scope.launch {
            try {
                task.job?.join()
                withContext(Dispatchers.IO) {
                    closeEngine(task)
                    for (file in files) {
                        val root = task.folder.canonicalFile
                        val path = requireNotNull(TaskFilePathPolicy.resolveChild(root, file.path)) {
                            "任务文件路径超出任务目录：${file.path}"
                        }
                        require(!path.exists() || path.delete()) { "删除失败：${file.path}" }
                        var parent = path.parentFile
                        while (parent != null && parent != root && parent.path.startsWith(root.path + File.separator)) {
                            if (!parent.isDirectory || parent.list()?.isNotEmpty() == true) break
                            if (!parent.delete()) break
                            parent = parent.parentFile
                        }
                    }
                    listOfNotNull(task.folder, task.destination)
                        .distinctBy { runCatching { it.canonicalPath }.getOrDefault(it.absolutePath) }
                        .forEach { TaskFilePathPolicy.deleteEmptyTaskDirectory(it, task.id) }
                }
                task.deletedFiles = task.deletedFiles + deleting
                task.deletingFiles = task.deletingFiles - deleting
                task.selected = task.selected - deleting
                task.pendingFileSelection = task.pendingFileSelection?.minus(deleting)
                if (task.playingIndex in deleting) { task.playingIndex = -1; task.streaming = false }
                task.files = task.files.map { if (it.index in deleting) it.copy(done = 0) else it }
                task.complete = allWantedFilesPresent(task)
                task.retainedCache = task.files.any { it.index in task.selected && it.index !in task.deletedFiles && it.done > 0L }
                task.status = "所选文件已删除，其他文件保留；任务已暂停"
                task.paused = wasPaused || task.complete || (task.selected.isEmpty() && !task.streaming)
                task.queued = !task.paused && task.selected.isNotEmpty()
            } catch (error: Exception) {
                task.deletingFiles = task.deletingFiles - deleting
                task.status = "删除失败：${error.localizedMessage}"
            }
            task.stopping = false; persist(); schedule()
        }
    }

    /** Delete one file after its player releases the torrent task. */
    fun deleteFileWhenDetached(task: TorrentTask, index: Int) {
        if (task.files.none { it.index == index && it.index !in task.deletedFiles }) return
        scope.launch {
            while (task.viewers > 0 && task.id in tasks) delay(50)
            if (task.id !in tasks) return@launch
            // Reuse the safe single-file deletion path so only this file is removed.
            deleteFiles(task, setOf(index))
        }
    }

    fun cancel(task: TorrentTask, delete: Boolean = false) {
        task.cancelled = true; task.paused = true; task.status = if (delete) "正在清理任务文件…" else "已取消，已下载文件保留"
        markDeleted(task.id)
        task.deleteQueued = true
        task.clearing = true
        LibraryStore.removeTaskDownloads(context, task.id)
        if (task.stopping) {
            scope.launch {
                while (task.stopping) delay(40)
                if (task.id in tasks) cancel(task, delete)
            }
            return
        }
        task.stopping = true
        task.clearing = task.deleteQueued
        task.handle = null
        task.job?.cancel()
        scope.launch {
            try {
            task.job?.join()
            withContext(Dispatchers.IO) {
                closeEngine(task)
                Ed2kLink.parse(task.source)?.let { link -> Ed2kDownloadBackend.remove(link, delete) }
                if (delete) {
                    val folders = listOfNotNull(task.folder, task.destination).map { it.canonicalFile }.distinct()
                    for (folder in folders) {
                        require(TaskFilePathPolicy.deleteTaskDirectory(folder, task.id)) { "任务文件删除失败：$folder" }
                    }
                    val metadata = File(context.filesDir, "${task.id}.torrent")
                    require(!metadata.exists() || metadata.delete()) { "种子元数据删除失败" }
                    listOf(File(context.filesDir, "torrent-session-state-${task.id}.bin"),
                        File(context.filesDir, "torrent-session-state-${task.id}.bin.tmp")).forEach { runCatching { it.delete() } }
                }
            }
            tasks.remove(task.id)
            LibraryStore.removeTaskDownloads(context, task.id)
            LibraryStore.removeTaskCaches(context, task.id)
            HistoryStore.removeTaskDownloads(context, task.id)
            PeerPool.remove(context, task.id)
            task.stopping = false; task.clearing = task.deleteQueued; persist(); schedule()
            } catch (error: Exception) {
                val ids = deletedTaskIds(context).toMutableSet()
                ids.remove(task.id)
                MagnetSettingsStore.prefs(context).edit().putStringSet(DELETED_TASKS, ids).commit()
                task.stopping = false; task.deleteQueued = false; task.clearing = false
                task.status = "清理失败：${error.localizedMessage}"
                persist()
            }
        }
        persist()
    }
    private fun closeEngine(task: TorrentTask) {
        val engine = task.engine
        task.handle = null; task.engine = null
        engine?.listener = null
        synchronized(task.nativeLock) { runCatching { engine?.stop() } }
    }
    fun clear(download: Boolean): Int {
        val values = tasks.values.filter { it.download == download && it.viewers == 0 }.toList()
        values.forEach { cancel(it, true) }
        return tasks.values.count { it.download == download && it.viewers > 0 }
    }
    private fun trimCaches() {
        val values = tasks.values.filter { !it.download && !it.retainedCache && !it.clearing }.sortedBy { it.lastUsed }
        var excess = values.size - MagnetSettingsStore.maxCaches(context)
        for (task in values) if (excess > 0 && task.viewers == 0) { cancel(task, true); excess-- }
    }
    fun persist() {
        if (!initialized) return
        val rows = JSONArray()
        val deleted = deletedTaskIds(context)
        tasks.values.filter { it.download && !it.clearing && it.id !in deleted }.forEach { LibraryStore.updateDownload(context, it.title, it.source, it.status, it.done, it.total) }
        tasks.values.filter { !it.clearing && it.id !in deleted }.forEach { rows.put(JSONObject().put("id", it.id).put("source", it.source).put("title", it.title)
            .put("folder", it.folder.absolutePath).put("destination", it.destination?.absolutePath ?: "").put("download", it.download).put("paused", it.paused)
            .put("files", JSONArray().also { a -> it.files.forEach { f -> a.put(JSONObject().put("index", f.index).put("path", f.path).put("size", f.size).put("done", f.done)) } }).put("deletedFiles", JSONArray(it.deletedFiles.toList())).put("retainedCache", it.retainedCache).put("downloadCreatedAt", it.downloadCreatedAt).put("cancelled", it.cancelled).put("complete", it.complete).put("verifiedComplete", it.verifiedComplete).put("selected", JSONArray(it.selected.toList())).put("playing", it.playingIndex).put("unplayableReason", it.unplayableReason)) }
        MagnetSettingsStore.prefs(context).edit().putString("torrent-tasks", rows.toString()).apply()
    }
    fun stopAll(reason: String = "后台服务已停止，已下载数据保留") {
        val values = tasks.values.toList()
        values.forEach { it.paused = true; it.engine?.pause(); it.job?.cancel(); it.status = reason }
        persist()
        scope.launch { values.forEach { it.job?.join(); withContext(Dispatchers.IO) { closeEngine(it) } } }
    }
    private fun cacheTorrentMetadata(task: TorrentTask, info: TorrentInfo, handle: TorrentHandle) {
        runCatching {
            val bytes = info.bencode(handle.trackers().map { it.url() }, handle.urlSeeds())
            val file = android.util.AtomicFile(File(context.filesDir, "${task.id}.torrent"))
            val output = file.startWrite()
            try {
                output.write(bytes)
                file.finishWrite(output)
            } catch (error: java.io.IOException) {
                file.failWrite(output)
                throw error
            }
        }.onFailure { android.util.Log.w("TorrentTasks", "Could not cache torrent metadata", it) }
    }

    private fun metadataSources(task: TorrentTask): List<String> {
        val hash = task.id
        val sources = Regex("(?i)[?&](xs|as)=([^&]+)").findAll(task.source)
            .mapNotNull { match ->
                val source = runCatching { java.net.URLDecoder.decode(match.groupValues[2], "UTF-8") }
                    .getOrNull() ?: return@mapNotNull null
                if (!source.startsWith("https://", true) && !source.startsWith("http://", true)) return@mapNotNull null
                val exact = match.groupValues[1].equals("xs", true)
                if (exact || Uri.parse(source).path?.endsWith(".torrent", true) == true) exact to source else null
            }
            .toList().sortedByDescending { it.first }.map { it.second }.distinct().take(4)
        val cacheSource = "https://itorrents.net/torrent/${hash.uppercase()}.torrent"
        return (sources + cacheSource).distinct()
    }

    private fun fetchMetadataFrom(source: String, hash: String): ByteArray? = runCatching {
        val connection = java.net.URL(source).openConnection() as java.net.HttpURLConnection
        try {
            connection.connectTimeout = MediaHttpTimeouts.CONNECT_TIMEOUT_MS
            connection.readTimeout = MediaHttpTimeouts.READ_TIMEOUT_MS
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
            if (connection.responseCode != 200) return@runCatching null
            val bytes = connection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > 2 * 1024 * 1024) return@runCatching null
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: return@runCatching null
            val info = TorrentInfo.bdecode(bytes)
            if (!info.infoHash().toString().equals(hash, true)) return@runCatching null
            bytes
        } finally { connection.disconnect() }
    }.getOrNull()
}

open class QuietTorrentListener : TorrentSessionListener {
    override fun onAddTorrent(handle: TorrentHandle, state: TorrentSessionStatus) = Unit
    override fun onMetadataReceived(handle: TorrentHandle, state: TorrentSessionStatus) = Unit
    override fun onPieceFinished(handle: TorrentHandle, state: TorrentSessionStatus) = Unit
    override fun onTorrentFinished(handle: TorrentHandle, state: TorrentSessionStatus) = Unit
    override fun onTorrentError(handle: TorrentHandle, state: TorrentSessionStatus) = Unit
    override fun onMetadataFailed(handle: TorrentHandle, state: TorrentSessionStatus) = Unit
    override fun onTorrentDeleteFailed(handle: TorrentHandle, state: TorrentSessionStatus) = Unit
    override fun onTorrentPaused(handle: TorrentHandle, state: TorrentSessionStatus) = Unit
    override fun onTorrentDeleted(handle: TorrentHandle, state: TorrentSessionStatus) = Unit
    override fun onTorrentRemoved(handle: TorrentHandle, state: TorrentSessionStatus) = Unit
    override fun onTorrentResumed(handle: TorrentHandle, state: TorrentSessionStatus) = Unit
    override fun onBlockUploaded(handle: TorrentHandle, state: TorrentSessionStatus) = Unit
}
