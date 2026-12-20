package com.omniplayer.magnet

import com.omniplayer.magnet.model.*
import com.omniplayer.core.*
import com.omniplayer.magnet.player.VlcVideoGeometry
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.media3.common.*
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.json.JSONObject

object TorrentNativeLibrary {
    // Load libtorrent before LibVLC. Both native engines include OpenSSL;
    // fixing symbol resolution order avoids allocator mismatches when a
    // torrent session starts after local video playback.
    private val loaded by lazy {
        runCatching { System.loadLibrary("torrent4j") }
            .onFailure { android.util.Log.e("OmniPlayer", "Could not preload libtorrent", it) }
    }

    fun preload() {
        loaded
    }
}

/** Media3 control-compatible software decoder for RealMedia containers. */
class VlcTorrentPlayer(context: Context, task: TorrentTask, private val file: TaskFile, readVerifiedLocalFile: Boolean = false, forceSoftware: Boolean = false) : SimpleBasePlayer(Looper.getMainLooper()) {
    data class TrackChoice(val id: Int, val label: String, val selected: Boolean)
    private val libraryContext = context.applicationContext
    private val torrentTask = task
    private val stream = if (readVerifiedLocalFile) null else TorrentHttpStream(task, file)
    // LibVLC's Android netconf reads Java's http.proxyHost/http.proxyPort and
    // routes even 127.0.0.1 loopback requests through the system proxy, which
    // cannot reach TorrentHttpStream. Clear them while this loopback player is
    // alive; Java-side callers already bypass the proxy explicitly.
    private val loopbackProxyBypass = if (stream != null) LoopbackVlcProxyBypass() else null
    private val mediaUri = stream?.uri ?: Uri.fromFile(StoredVideos.verifiedLocalFile(task, file) ?: java.io.File(task.folder, file.path))
    private val subtitleStreams = mutableListOf<TorrentHttpStream>()
    // The source already waits for a verified torrent piece. Long VLC network
    // caching thresholds therefore delay startup without adding data integrity.
    private val networkCachingMs = 250
    init {
        TorrentNativeLibrary.preload()
    }
    private val library = LibVLC(context.applicationContext, arrayListOf(
        "--network-caching=$networkCachingMs", "--file-caching=300", "--no-video-title-show", "--drop-late-frames",
        // avformat attaches VLC's prefetch stream filter to HTTP sources and its
        // default multi-megabyte buffer reads the entire container ahead of the
        // demuxer, so playback only starts once the whole file is downloaded.
        // Bound it to a single torrent piece and let the demuxer pull on demand.
        // prefetch-buffer-size is expressed in KiB; 32 KiB matches one torrent piece.
        "--prefetch-buffer-size=32", "--prefetch-read-size=32768", "--prefetch-seek-threshold=65536"
    ).apply {
        if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) add("--verbose=2")
    })
    private val decoder = MediaPlayer(library)
    private val main = Handler(Looper.getMainLooper())
    private val item = MediaItem.fromUri(mediaUri)
    private var wanted = false
    private var ready = false
    private var ended = false
    private var released = false
    private var speed = 1f
    private var volume = 1f
    private var error: PlaybackException? = null
    private var videoSize = VideoSize.UNKNOWN
    private var rendered = false
    private var output: Any? = null
    private var outputLayoutListener: View.OnLayoutChangeListener? = null
    private var outputWindowWidth = 0
    private var outputWindowHeight = 0
    private var pendingSeek: Long? = null
    @Volatile private var durationHintMs = MediaFacts.read(libraryContext, StoredVideos.fileSource(task, file)).first
    private var playingEventAt = 0L
    private var bufferingTransitions = 0
    private var audioPreferenceApplied = false
    private var subtitlePreferenceApplied = false
    @Volatile private var lastEvent = "created"
    @Volatile private var lastAction = ""
    @Volatile private var lastVoutCount = 0
    private val recentEvents = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val refresh = object : Runnable {
        override fun run() { if (!released) {
            restoreSavedTracks()
            // Older AVI streams occasionally expose the real video ES after
            // LibVLC has already selected its synthetic "Disable" entry.
            // Re-select the first decodable video track as soon as demux adds it.
            if (decoder.videoTrack < 0) {
                val trackId = decoder.videoTracks.orEmpty().firstOrNull { it.id >= 0 }?.id
                    ?: decoder.media?.let { media ->
                        (0 until media.trackCount).asSequence().mapNotNull { media.getTrack(it) as? IMedia.VideoTrack }
                            .firstOrNull { it.id >= 0 }?.id
                    }
                trackId?.let { id ->
                    decoder.setVideoTrack(id)
                    lastAction = "select-video-track:$id"
                }
            }
            publishVideoSizeFromSelectedTrack()
            if (ready && wanted && playingEventAt > 0 && android.os.SystemClock.elapsedRealtime() - playingEventAt > 120_000 &&
                !MediaFormats.hasRenderableTracks(file.path, videoSize.height, decoder.audioTracksCount)) {
                error = PlaybackException("视频轨道未输出画面；文件可能损坏或视频编码不受支持", null, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
            }
            invalidateState(); main.postDelayed(this, 250)
        } }
    }
    private fun restoreSavedTracks() {
        val currentAudioChoices = decoder.audioTracks.orEmpty().filter { it.id >= 0 }
        if (audioPreferenceApplied && currentAudioChoices.isNotEmpty() && currentAudioChoices.none { it.id == decoder.audioTrack }) {
            audioPreferenceApplied = false
        }
        if (!audioPreferenceApplied) {
            val choices = currentAudioChoices
            val saved = TrackPreferenceStore.read(libraryContext, torrentTask.id, file.index, C.TRACK_TYPE_AUDIO)
            val signatures = choices.map { TrackPreferenceStore.signature(it.name.orEmpty()) }
            val currentIndex = choices.indexOfFirst { it.id == decoder.audioTrack }
            val selectedIndex = TrackPreferenceStore.resolveAudioTrackIndex(saved, currentIndex, signatures)
            if (selectedIndex >= 0) {
                val selected = choices[selectedIndex]
                if (selected.id != decoder.audioTrack) decoder.setAudioTrack(selected.id)
                audioPreferenceApplied = true
            }
        }
        if (!subtitlePreferenceApplied) {
            val saved = TrackPreferenceStore.read(libraryContext, torrentTask.id, file.index, C.TRACK_TYPE_TEXT)
            if (saved == null) subtitlePreferenceApplied = true
            else if (saved.mode == "off") { decoder.setSpuTrack(-1); subtitlePreferenceApplied = true }
            else if (decoder.spuTracksCount > 0) {
                val choices = decoder.spuTracks.orEmpty()
                val choice = choices.getOrNull(TrackPreferenceStore.resolveIndex(
                    saved, choices.map { TrackPreferenceStore.signature(it.name.orEmpty()) }
                ))
                if (choice != null) { decoder.setSpuTrack(choice.id); subtitlePreferenceApplied = true }
            }
        }
    }
    fun debugInfo() = (stream?.debugInfo() ?: JSONObject().put("source", "verified-local-file")).put("vlcLastEvent", lastEvent).put("vlcLastAction", lastAction)
        .put("vlcIsPlaying", decoder.isPlaying).put("vlcVideoTracks", decoder.videoTracksCount)
        .put("vlcAudioTracks", decoder.audioTracksCount).put("vlcSelectedAudioTrack", decoder.audioTrack)
        .put("vlcLengthMs", decoder.length).put("vlcTimeMs", decoder.time)
        .put("vlcSelectedVideoTrack", decoder.videoTrack).put("vlcVideoTrackChoices", org.json.JSONArray(decoder.videoTracks.orEmpty().map { "${it.id}:${it.name}" }))
        .put("vlcCurrentVideoTrack", decoder.currentVideoTrack?.let { track ->
            JSONObject().put("id", track.id).put("codec", track.codec).put("originalCodec", track.originalCodec)
                .put("width", track.width).put("height", track.height).put("bitrate", track.bitrate)
                .put("frameRate", "${track.frameRateNum}/${track.frameRateDen}")
        } ?: JSONObject())
        .put("vlcMediaTracks", org.json.JSONArray().also { rows ->
            decoder.media?.let { media ->
                for (index in 0 until media.trackCount.coerceAtMost(12)) {
                    media.getTrack(index)?.let { track ->
                        rows.put(JSONObject().put("id", track.id).put("type", track.type).put("codec", track.codec)
                            .put("originalCodec", track.originalCodec).put("description", track.description).put("bitrate", track.bitrate)
                            .put("videoSize", (track as? IMedia.VideoTrack)?.let { "${it.width}x${it.height}" }.orEmpty())
                            .put("audio", (track as? IMedia.AudioTrack)?.let { "${it.channels}ch@${it.rate}" }.orEmpty()))
                    }
                }
            }
        })
        .put("vlcVoutEventCount", lastVoutCount)
        .put("vlcBufferingTransitions", bufferingTransitions)
        .put("vlcPlaybackError", error?.message.orEmpty()).put("vlcRecentEvents", org.json.JSONArray(recentEvents))
        .put("videoSize", "${videoSize.width}x${videoSize.height}")
        .put("voutWindowSize", "${outputWindowWidth}x${outputWindowHeight}")
        .put("videoOutputClass", output?.javaClass?.name.orEmpty()).put("vlcViewsAttached", decoder.vlcVout.areViewsAttached())

    /** Expose LibVLC's actual elementary stream tracks to the shared player UI. */
    fun audioTrackChoices(): List<TrackChoice> = decoder.audioTracks.orEmpty().filter { it.id >= 0 }.map { track ->
        TrackChoice(track.id, track.name?.takeIf(String::isNotBlank) ?: "音轨 ${track.id}", track.id == decoder.audioTrack)
    }

    fun subtitleTrackChoices(): List<TrackChoice> = decoder.spuTracks.orEmpty().map { track ->
        TrackChoice(track.id, track.name?.takeIf(String::isNotBlank) ?: "字幕 ${track.id}", track.id == decoder.spuTrack)
    }

    fun selectAudioTrack(id: Int) { decoder.setAudioTrack(id) }
    fun selectAutomaticAudioTrack() {
        decoder.audioTracks.orEmpty().firstOrNull { it.id >= 0 }?.let { decoder.setAudioTrack(it.id) }
    }
    fun selectSubtitleTrack(id: Int) { decoder.setSpuTrack(id) }

    init {
        val media = Media(library, mediaUri)
        // Media3 sends unsupported codecs here with forceSoftware=true. Also
        // respect containers whose default path is already assigned to software
        // decoding. This must disable MediaCodec inside LibVLC, not only swap
        // player implementations, or the fallback can repeat the same failure.
        val softwareDecode = forceSoftware || MediaFormats.useSoftware(file.path)
        val legacyAvi = MediaFormats.extension(file.path) in setOf("avi", "divx")
        media.setHWDecoderEnabled(!softwareDecode, false)
        if (legacyAvi) {
            // Native "avi" demuxer waits for the trailing idx1 index before it
            // decodes frame 1, so a file whose tail index pieces are missing
            // (typical when the swarm only seeds the leading 80%) never starts.
            // FFmpeg's demuxer decodes from the verified contiguous prefix and
            // builds its index as it reads, so AVI can stream while downloading.
            media.addOption(":demux=avformat")
        } else if (MediaFormats.extension(file.path) in setOf("m2ts", "mts", "m2t")) {
            // MPEG-2 transport streams often carry multiple elementary streams;
            // FFmpeg's demuxer preserves their IDs and handles Blu-ray packet framing.
            media.addOption(":demux=avformat")
        }
        decoder.media = media; media.release()
        val directory = file.path.substringBeforeLast('/', "")
        task.files.filter { candidate ->
                candidate.path.substringBeforeLast('/', "") == directory &&
                (!readVerifiedLocalFile || StoredVideos.verifiedLocalFile(task, candidate) != null) &&
                candidate.path.substringAfterLast('.', "").lowercase() in setOf("srt", "vtt", "ass", "ssa")
        }.forEachIndexed { index, subtitle ->
            val subtitleUri = if (readVerifiedLocalFile) Uri.fromFile(StoredVideos.verifiedLocalFile(task, subtitle)!!) else TorrentHttpStream(task, subtitle).let { stream -> subtitleStreams += stream; stream.uri }
            val added = runCatching {
                decoder.addSlave(IMedia.Slave.Type.Subtitle, subtitleUri, index == 0)
            }.isSuccess
            if (!added && !readVerifiedLocalFile) subtitleStreams.removeLastOrNull()?.close()
        }
        decoder.setEventListener { event ->
            lastEvent = event.type.toString()
            if (event.type == MediaPlayer.Event.Vout) lastVoutCount = event.voutCount
            if (recentEvents.size >= 24) recentEvents.removeAt(0)
            recentEvents.add(when (event.type) {
                MediaPlayer.Event.Vout -> "Vout:${event.voutCount}"
                MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESDeleted, MediaPlayer.Event.ESSelected -> "${event.type}:es=${event.esChangedType}:${event.esChangedID}"
                else -> event.type.toString()
            })
            main.post {
            if (!released) {
                when (event.type) {
                    MediaPlayer.Event.Playing -> { playingEventAt = android.os.SystemClock.elapsedRealtime(); ready = true; ended = false; decoder.setRate(speed); if (!applyPendingSeek()) retryPendingSeek(0) }
                    MediaPlayer.Event.Buffering -> {
                        if (ready && event.buffering < 100f) bufferingTransitions++
                        ready = event.buffering >= 100f
                    }
                    MediaPlayer.Event.Vout -> publishVideoSizeFromSelectedTrack()
                    MediaPlayer.Event.EndReached -> {
                        if (decoder.videoTracksCount <= 0 && decoder.audioTracksCount <= 0) error = PlaybackException("文件没有可解码的音视频轨道", null, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED)
                        else ended = true
                    }
                    MediaPlayer.Event.EncounteredError -> error = PlaybackException("兼容解码器无法读取视频流", null, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
                }
                invalidateState()
            }
            }
        }
        main.post(refresh)
    }
    override fun getState(): State {
        if (released) return State.Builder().build()
        // The demuxer can transiently report length 0 while it rebuffers on a
        // torrent piece or re-opens the range request. Latch the largest known
        // duration so the timeline never collapses back to 00:00 mid-playback.
        val engineLength = decoder.length
        if (engineLength > durationHintMs) durationHintMs = engineLength
        val duration = maxOf(engineLength, durationHintMs)
        val canPlay = ready && MediaFormats.hasRenderableTracks(file.path, videoSize.height, decoder.audioTracksCount)
        val data = MediaItemData.Builder(item.mediaId.ifEmpty { mediaUri.toString() }).setMediaItem(item)
            .setDurationUs(if (duration > 0) duration * 1000 else C.TIME_UNSET).setIsSeekable(true).build()
        val commands = Player.Commands.Builder().addAll(Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP,
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD,
            Player.COMMAND_SET_SPEED_AND_PITCH, Player.COMMAND_SET_VOLUME, Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE,
            Player.COMMAND_GET_METADATA, Player.COMMAND_GET_TRACKS, Player.COMMAND_SET_VIDEO_SURFACE, Player.COMMAND_RELEASE).build()
        val playbackState = if (error != null) Player.STATE_IDLE else if (ended) Player.STATE_ENDED else if (canPlay) Player.STATE_READY else Player.STATE_BUFFERING
        val state = State.Builder().setAvailableCommands(commands).setPlaylist(listOf(data)).setCurrentMediaItemIndex(0)
            .setPlayWhenReady(wanted, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(playbackState).setPlayerError(error).setPlaybackParameters(PlaybackParameters(speed)).setVolume(volume)
            .setSeekBackIncrementMs(15000).setSeekForwardIncrementMs(15000).setVideoSize(videoSize)
            .setNewlyRenderedFirstFrame(rendered).setContentPositionMs(decoder.time.coerceAtLeast(0))
            .setContentBufferedPositionMs { decoder.time.coerceAtLeast(0) }
        if (playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED && !canPlay) state.setIsLoading(true)
        return state.build()
    }
    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        wanted = playWhenReady
        lastAction = if (wanted) "play" else "pause"
        if (wanted) decoder.play() else decoder.pause()
        return Futures.immediateVoidFuture()
    }
    override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()
    override fun handleStop(): ListenableFuture<*> { wanted = false; decoder.stop(); return Futures.immediateVoidFuture() }
    override fun handleSetPlaybackParameters(playbackParameters: PlaybackParameters): ListenableFuture<*> {
        speed = playbackParameters.speed; decoder.setRate(speed); return Futures.immediateVoidFuture()
    }
    override fun handleSetVolume(volume: Float): ListenableFuture<*> {
        this.volume = volume.coerceIn(0f, 1f)
        decoder.setVolume((this.volume * 100).toInt())
        invalidateState()
        return Futures.immediateVoidFuture()
    }
    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val target = positionMs.coerceAtLeast(0)
        val duration = decoder.length.takeIf { it > 0L } ?: durationHintMs
        pendingSeek = target.takeIf { decoder.length <= 0L }
        if (pendingSeek != null) retryPendingSeek(0)
        stream?.cancelPendingReadsForSeek()
        if (duration > 0L) {
            // VLC may leave old HTTP range reads blocked on missing torrent
            // blocks. Retire those requests before starting the new seek.
            decoder.setTime(target.coerceAtMost((duration - 1_000L).coerceAtLeast(0L)))
        }
        ended = false
        invalidateState()
        return Futures.immediateVoidFuture()
    }

    /** Apply a queued resume seek once the demuxer knows the real duration.
     *  LibVLC reports length 0 right after Playing, so an unclamped seek there
     *  would jump past EOF and blank the timeline; retry until length arrives. */
    private fun applyPendingSeek(): Boolean {
        val target = pendingSeek ?: return true
        val length = decoder.length
        if (length <= 0L) return false
        decoder.setTime(target.coerceAtMost((length - 1_000L).coerceAtLeast(0L)))
        pendingSeek = null
        return true
    }

    private fun retryPendingSeek(attempt: Int) {
        if (attempt >= 50) return
        main.postDelayed({
            if (!released && !applyPendingSeek()) retryPendingSeek(attempt + 1)
        }, 200L)
    }

    fun updateDurationHint(durationMs: Long) {
        if (durationMs <= durationHintMs) return
        durationHintMs = durationMs
        applyPendingSeek()
        invalidateState()
    }
    override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> {
        if (output === videoOutput) return Futures.immediateVoidFuture()
        (output as? View)?.let { previous -> outputLayoutListener?.let(previous::removeOnLayoutChangeListener) }
        outputLayoutListener = null
        outputWindowWidth = 0
        outputWindowHeight = 0
        decoder.vlcVout.detachViews(); output = videoOutput
        when (videoOutput) {
            is SurfaceView -> {
                decoder.vlcVout.setVideoView(videoOutput)
                observeVideoOutputSize(videoOutput)
                decoder.vlcVout.attachViews { _, width, height, visibleWidth, visibleHeight, sarNum, sarDen ->
                    onVlcVideoLayout(width, height, visibleWidth, visibleHeight, sarNum, sarDen)
                }
                updateVideoOutputSize(videoOutput)
            }
            is SurfaceHolder -> {
                decoder.vlcVout.setVideoSurface(videoOutput.surface, videoOutput)
                decoder.vlcVout.attachViews { _, width, height, visibleWidth, visibleHeight, sarNum, sarDen ->
                    onVlcVideoLayout(width, height, visibleWidth, visibleHeight, sarNum, sarDen)
                }
            }
            is Surface -> {
                decoder.vlcVout.setVideoSurface(videoOutput, null)
                decoder.vlcVout.attachViews { _, width, height, visibleWidth, visibleHeight, sarNum, sarDen ->
                    onVlcVideoLayout(width, height, visibleWidth, visibleHeight, sarNum, sarDen)
                }
            }
            is TextureView -> {
                // Keep one TextureView attached across orientation changes.
                // Notify VLC about size changes without detaching its output.
                decoder.vlcVout.setVideoView(videoOutput)
                observeVideoOutputSize(videoOutput)
                decoder.vlcVout.attachViews { _, width, height, visibleWidth, visibleHeight, sarNum, sarDen ->
                    onVlcVideoLayout(width, height, visibleWidth, visibleHeight, sarNum, sarDen)
                }
                updateVideoOutputSize(videoOutput)
            }
        }
        return Futures.immediateVoidFuture()
    }

    private fun observeVideoOutputSize(view: View) {
        val listener = View.OnLayoutChangeListener { changed, _, _, _, _, _, _, _, _ ->
            if (changed === output) updateVideoOutputSize(changed)
        }
        outputLayoutListener = listener
        view.addOnLayoutChangeListener(listener)
    }

    private fun updateVideoOutputSize(view: View) {
        if (released || output !== view || !view.isAttachedToWindow || !decoder.vlcVout.areViewsAttached()) return
        val width = view.width
        val height = view.height
        if (width <= 0 || height <= 0 || (width == outputWindowWidth && height == outputWindowHeight)) return
        decoder.vlcVout.setWindowSize(width, height)
        outputWindowWidth = width
        outputWindowHeight = height
        lastAction = "vout-window-size:${width}x$height"
    }

    private fun onVlcVideoLayout(
        width: Int,
        height: Int,
        visibleWidth: Int,
        visibleHeight: Int,
        sarNum: Int,
        sarDen: Int,
    ) {
        main.post {
            if (!released) {
                if (width > 0 && height > 0) {
                    videoSize = VlcVideoGeometry.toMedia3VideoSize(
                        width, height, visibleWidth, visibleHeight, sarNum, sarDen
                    )
                    rendered = true
                    if (torrentTask.renderedFrameAt == 0L) torrentTask.renderedFrameAt = System.currentTimeMillis()
                } else {
                    lastAction = "ignored-invalid-video-layout:${width}x${height}"
                }
                invalidateState()
            }
        }
    }
    /** AVI demuxers can create a Vout and decode frames without delivering the layout callback. */
    private fun publishVideoSizeFromSelectedTrack() {
        if (lastVoutCount <= 0 || !decoder.vlcVout.areViewsAttached()) return
        val track = decoder.currentVideoTrack ?: return
        if (track.width > 0 && track.height > 0 && videoSize.height <= 0) {
            videoSize = VideoSize(track.width, track.height, 0, 1f)
            rendered = true
            if (torrentTask.renderedFrameAt == 0L) torrentTask.renderedFrameAt = System.currentTimeMillis()
            invalidateState()
        }
    }
    override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> {
        if (videoOutput == null || output === videoOutput) {
            (output as? View)?.let { current -> outputLayoutListener?.let(current::removeOnLayoutChangeListener) }
            outputLayoutListener = null
            outputWindowWidth = 0
            outputWindowHeight = 0
            decoder.vlcVout.detachViews()
            output = null
        }
        return Futures.immediateVoidFuture()
    }
    override fun handleRelease(): ListenableFuture<*> {
        released = true; wanted = false; main.removeCallbacks(refresh)
        (output as? View)?.let { current -> outputLayoutListener?.let(current::removeOnLayoutChangeListener) }
        outputLayoutListener = null
        decoder.setEventListener(null); decoder.vlcVout.detachViews(); decoder.stop(); decoder.release()
        stream?.close(); subtitleStreams.forEach { it.close() }; subtitleStreams.clear(); library.release()
        loopbackProxyBypass?.close()
        return Futures.immediateVoidFuture()
    }
}

private class LoopbackVlcProxyBypass : AutoCloseable {
    private val savedHost = System.getProperty("http.proxyHost")
    private val savedPort = System.getProperty("http.proxyPort")

    init {
        System.clearProperty("http.proxyHost")
        System.clearProperty("http.proxyPort")
    }

    override fun close() {
        savedHost?.let { System.setProperty("http.proxyHost", it) } ?: System.clearProperty("http.proxyHost")
        savedPort?.let { System.setProperty("http.proxyPort", it) } ?: System.clearProperty("http.proxyPort")
    }
}